'use strict';
const test = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const http = require('node:http');
const { createServer } = require('../lib/server');
const { getControl, readJson, paths, slotPaths, setControl, getWake } = require('../lib/state');
const { appendRun, getSkip, failuresInRow } = require('../lib/history');

const TOKEN = 'tok-secret-123';

async function setup(t) {
  const rootDir = fs.mkdtempSync(path.join(os.tmpdir(), 'ahms-srv-'));
  fs.copyFileSync(path.join(__dirname, '..', 'config.example.json'), path.join(rootDir, 'config.example.json'));
  const calls = { stopNow: 0 };
  const server = createServer({ rootDir, port: 0, token: TOKEN, controller: { stopNow: () => { calls.stopNow++; } } });
  t.after(() => { server.close(); fs.rmSync(rootDir, { recursive: true, force: true }); });
  await new Promise((resolve) => (server.listening ? resolve() : server.once('listening', resolve)));
  return { rootDir, server, calls };
}

function request(server, { method = 'GET', url = '/', headers = {}, body, host, origin } = {}) {
  const { port } = server.address();
  const h = { Host: host || `127.0.0.1:${port}`, ...headers };
  if (origin) h.Origin = origin;
  let payload = body;
  if (body !== undefined && typeof body !== 'string') payload = JSON.stringify(body);
  if (payload !== undefined) h['Content-Length'] = Buffer.byteLength(payload);
  return new Promise((resolve, reject) => {
    const req = http.request({ host: '127.0.0.1', port, method, path: url, headers: h }, (res) => {
      let data = '';
      res.on('data', (c) => (data += c));
      res.on('end', () => resolve({ status: res.statusCode, headers: res.headers, body: data }));
    });
    req.on('error', reject);
    if (payload !== undefined) req.write(payload);
    req.end();
  });
}

const post = (s, url, body, extra = {}) =>
  request(s, { method: 'POST', url, body, headers: { 'X-Runner-Token': TOKEN, ...(extra.headers || {}) }, ...extra, });

test('binds to 127.0.0.1 only', async (t) => {
  const { server } = await setup(t);
  assert.strictEqual(server.address().address, '127.0.0.1');
});

test('POST without token -> 403', async (t) => {
  const { server } = await setup(t);
  const r = await request(server, { method: 'POST', url: '/api/control', body: { command: 'run' } });
  assert.strictEqual(r.status, 403);
});

test('POST with wrong token -> 403', async (t) => {
  const { server } = await setup(t);
  const r = await request(server, { method: 'POST', url: '/api/control', body: { command: 'run' }, headers: { 'X-Runner-Token': 'nope' } });
  assert.strictEqual(r.status, 403);
});

test('POST with foreign Origin -> 403', async (t) => {
  const { server } = await setup(t);
  const r = await post(server, '/api/control', { command: 'run' }, { origin: 'http://evil.example' });
  assert.strictEqual(r.status, 403);
});

test('POST with wrong Host -> 403', async (t) => {
  const { server } = await setup(t);
  const r = await post(server, '/api/control', { command: 'run' }, { host: 'evil.example' });
  assert.strictEqual(r.status, 403);
});

test('GET with wrong Host -> 403 (DNS rebinding)', async (t) => {
  const { server } = await setup(t);
  const r = await request(server, { url: '/api/status', host: 'evil.example' });
  assert.strictEqual(r.status, 403);
});

test('POST with localhost Host and Origin is allowed', async (t) => {
  const { server, rootDir } = await setup(t);
  const { port } = server.address();
  const r = await post(server, '/api/control', { command: 'run' }, { host: `localhost:${port}`, origin: `http://localhost:${port}` });
  assert.strictEqual(r.status, 200);
  assert.strictEqual(getControl(rootDir), 'run');
});

test('control run with token -> control.json is run', async (t) => {
  const { server, rootDir } = await setup(t);
  const r = await post(server, '/api/control', { command: 'run' });
  assert.strictEqual(r.status, 200);
  assert.deepStrictEqual(readJson(paths(rootDir).control), { cmd: 'run' });
});

test('stop-now calls controller.stopNow', async (t) => {
  const { server, calls } = await setup(t);
  const r = await post(server, '/api/control', { command: 'stop-now' });
  assert.strictEqual(r.status, 200);
  assert.strictEqual(calls.stopNow, 1);
});

test('unknown control command -> 400', async (t) => {
  const { server } = await setup(t);
  const r = await post(server, '/api/control', { command: 'explode' });
  assert.strictEqual(r.status, 400);
});

test('bad issue key -> 400', async (t) => {
  const { server, rootDir } = await setup(t);
  for (const url of ['/api/skip', '/api/retry']) {
    const r = await post(server, url, { issue: 'WFM-1; rm' });
    assert.strictEqual(r.status, 400);
  }
  const a = await post(server, '/api/answer', { issue: 'nope', answer: 'x' });
  assert.strictEqual(a.status, 400);
  assert.deepStrictEqual(getSkip(rootDir), []);
});

test('skip and retry', async (t) => {
  const { server, rootDir } = await setup(t);
  assert.strictEqual((await post(server, '/api/skip', { issue: 'AHMS-5' })).status, 200);
  assert.deepStrictEqual(getSkip(rootDir), ['AHMS-5']);
  assert.strictEqual((await post(server, '/api/retry', { issue: 'AHMS-5' })).status, 200);
  assert.deepStrictEqual(getSkip(rootDir), []);
  assert.deepStrictEqual(readJson(paths(rootDir).pendingJira).unblock, ['AHMS-5']);
});

test('retry resets the failure streak', async (t) => {
  const { server, rootDir } = await setup(t);
  for (let i = 0; i < 3; i++) appendRun(rootDir, { issue: 'AHMS-5', outcome: 'failed', startedAt: new Date().toISOString() });
  assert.strictEqual(failuresInRow(rootDir, 'AHMS-5'), 3);
  await post(server, '/api/retry', { issue: 'AHMS-5' });
  assert.strictEqual(failuresInRow(rootDir, 'AHMS-5'), 0);
});

test('answer writes the answer; no open question -> 400 without stack', async (t) => {
  const { server, rootDir } = await setup(t);
  const bad = await post(server, '/api/answer', { issue: 'AHMS-9', answer: 'yes' });
  assert.strictEqual(bad.status, 400);
  assert.ok(!/\bat \w/.test(bad.body));
  fs.writeFileSync(paths(rootDir).needsHuman, '## AHMS-9 \u00b7 2026-12-18\nWhich colour?\n');
  const ok = await post(server, '/api/answer', { issue: 'AHMS-9', answer: 'blue' });
  assert.strictEqual(ok.status, 200);
  assert.match(fs.readFileSync(paths(rootDir).needsHuman, 'utf8'), /Answer: blue/);
});

test('settings rejects negative and unknown keys, writes nothing', async (t) => {
  const { server, rootDir } = await setup(t);
  for (const body of [{ maxRunsPerDay: -1 }, { maxRunsPerDay: 1.5 }, { maxRunsPerDay: '3' }, { port: 80 }, { claudeCmd: 'x' }, { maxRunsPerDay: 3, evil: 1 }]) {
    const r = await post(server, '/api/settings', body);
    assert.strictEqual(r.status, 400, JSON.stringify(body));
  }
  assert.ok(!fs.existsSync(paths(rootDir).settings));
});

test('settings above the per-key maximum are rejected with a clear message', async (t) => {
  const { server, rootDir } = await setup(t);
  const r = await post(server, '/api/settings', { runTimeoutMin: 40000 });
  assert.strictEqual(r.status, 400);
  assert.match(r.body, /runTimeoutMin must be between 1 and 1440/);
  assert.strictEqual((await post(server, '/api/settings', { runTimeoutMin: 1440 })).status, 200);
  assert.ok(!('runTimeoutMin' in readJson(paths(rootDir).settings)) || readJson(paths(rootDir).settings).runTimeoutMin === 1440);
});

test('status exposes the setting limits for the page', async (t) => {
  const { server } = await setup(t);
  const s = JSON.parse((await request(server, { url: '/api/status' })).body);
  assert.strictEqual(s.limits.runTimeoutMin, 1440);
});

test('settings valid values merge into existing overrides', async (t) => {
  const { server, rootDir } = await setup(t);
  fs.mkdirSync(paths(rootDir).stateDir, { recursive: true });
  fs.writeFileSync(paths(rootDir).settings, JSON.stringify({ model: 'm1', maxRunsPerDay: 2 }));
  const r = await post(server, '/api/settings', { maxRunsPerDay: 7 });
  assert.strictEqual(r.status, 200);
  assert.deepStrictEqual(readJson(paths(rootDir).settings), { model: 'm1', maxRunsPerDay: 7 });
});

test('status has the documented shape and no token or claudeCmd', async (t) => {
  const { server, rootDir } = await setup(t);
  const p = paths(rootDir);
  fs.mkdirSync(p.logsDir, { recursive: true });
  const lines = Array.from({ length: 300 }, (_, i) => `line ${i}`).join('\n');
  fs.writeFileSync(path.join(p.logsDir, 'old.log'), 'old');
  const newest = path.join(p.logsDir, 'new.log');
  fs.writeFileSync(newest, lines);
  const future = new Date(Date.now() + 5000);
  fs.utimesSync(newest, future, future);
  const now = new Date().toISOString();
  appendRun(rootDir, { issue: 'AHMS-1', outcome: 'merged', startedAt: now, endedAt: now, log: 'x' });
  appendRun(rootDir, { issue: 'AHMS-2', outcome: 'failed', startedAt: now, endedAt: now, log: 'y' });
  const r = await request(server, { url: '/api/status' });
  assert.strictEqual(r.status, 200);
  assert.match(r.headers['content-type'], /application\/json/);
  assert.strictEqual(r.headers['cache-control'], 'no-store');
  assert.ok(!r.body.includes(TOKEN));
  const s = JSON.parse(r.body);
  assert.deepStrictEqual(s.status, { state: 'stopped', message: '', control: 'stop' });
  assert.strictEqual(s.progress, null);
  assert.ok(!('claudeCmd' in s.settings));
  assert.deepStrictEqual(s.today, { runs: 2, merged: 1, blocked: 0 });
  assert.deepStrictEqual(s.skip, []);
  assert.deepStrictEqual(s.questions, []);
  const tail = s.logTail.split('\n');
  assert.strictEqual(tail.length, 200);
  assert.strictEqual(tail[199], 'line 299');
});

test('status logTail reads only the end of a very large log', async (t) => {
  const { server, rootDir } = await setup(t);
  fs.mkdirSync(paths(rootDir).logsDir, { recursive: true });
  const big = Array.from({ length: 10 }, (_, i) => `L${i}:` + 'x'.repeat(100 * 1024));
  fs.writeFileSync(path.join(paths(rootDir).logsDir, 'big.log'), big.join('\n'));
  const s = JSON.parse((await request(server, { url: '/api/status' })).body);
  const lines = s.logTail.split('\n');
  assert.ok(lines.length <= 4, `read too much: ${lines.length} lines`);
  assert.ok(lines[lines.length - 1].startsWith('L9:'));
  assert.ok(lines.every((l) => /^L\d:x+$/.test(l)), 'a cut first line must be dropped');
  assert.ok(s.logTail.length < 400 * 1024);
});

test('status logTail is empty with no logs', async (t) => {
  const { server } = await setup(t);
  const s = JSON.parse((await request(server, { url: '/api/status' })).body);
  assert.strictEqual(s.logTail, '');
});

test('GET / 404 when page missing; replaces every __TOKEN__ with security headers when present', async (t) => {
  const { server, rootDir } = await setup(t);
  assert.strictEqual((await request(server, { url: '/' })).status, 404);
  fs.mkdirSync(path.join(rootDir, 'public'), { recursive: true });
  fs.writeFileSync(path.join(rootDir, 'public', 'monitor.html'), '<a>__TOKEN__</a><b>__TOKEN__</b>');
  const r = await request(server, { url: '/' });
  assert.strictEqual(r.status, 200);
  assert.strictEqual(r.body, `<a>${TOKEN}</a><b>${TOKEN}</b>`);
  assert.strictEqual(r.headers['content-type'], 'text/html; charset=utf-8');
  assert.strictEqual(r.headers['cache-control'], 'no-store');
  assert.strictEqual(r.headers['x-frame-options'], 'DENY');
  assert.strictEqual(r.headers['content-security-policy'], "default-src 'self'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; frame-ancestors 'none'");
});

test('body over 16 KB -> 413; bad JSON -> 400; unknown route -> 404', async (t) => {
  const { server } = await setup(t);
  const big = await post(server, '/api/control', 'x'.repeat(20000));
  assert.strictEqual(big.status, 413);
  const bad = await post(server, '/api/control', '{not json');
  assert.strictEqual(bad.status, 400);
  assert.strictEqual((await request(server, { url: '/nope' })).status, 404);
  assert.strictEqual((await post(server, '/api/nope', {})).status, 404);
});

test('the real page at / has the token injected and no __TOKEN__ left', async (t) => {
  const { rootDir, server } = await setup(t);
  fs.mkdirSync(path.join(rootDir, 'public'), { recursive: true });
  fs.copyFileSync(path.join(__dirname, '..', 'public', 'monitor.html'), path.join(rootDir, 'public', 'monitor.html'));
  const r = await request(server, { url: '/' });
  assert.strictEqual(r.status, 200);
  assert.ok(r.body.includes(TOKEN));
  assert.ok(!r.body.includes('__TOKEN__'));
  assert.ok(r.body.includes('X-Runner-Token'));
});

test('GET /control redirects to / (302), with no page of its own and no token in the redirect', async (t) => {
  const { server } = await setup(t);
  const r = await request(server, { url: '/control' });
  assert.strictEqual(r.status, 302);
  assert.strictEqual(r.headers.location, '/');
  assert.ok(!r.body.includes(TOKEN));
});

test('wake: Start (even when already running), answer and retry each bump the wake counter; pause, stop and skip do not', async (t) => {
  const { server, rootDir } = await setup(t);
  fs.writeFileSync(paths(rootDir).needsHuman, '## AHMS-9 \u00b7 2026-12-18\nWhich colour?\n');
  const w = () => getWake(rootDir);
  const w0 = w();
  await post(server, '/api/control', { command: 'run' });
  const w1 = w();
  assert.notStrictEqual(w1, w0);
  await post(server, '/api/control', { command: 'run' }); // already running: still wakes
  const w2 = w();
  assert.notStrictEqual(w2, w1);
  assert.strictEqual((await post(server, '/api/answer', { issue: 'AHMS-9', answer: 'blue' })).status, 200);
  const w3 = w();
  assert.notStrictEqual(w3, w2);
  assert.strictEqual((await post(server, '/api/retry', { issue: 'AHMS-5' })).status, 200);
  const w4 = w();
  assert.notStrictEqual(w4, w3);
  await post(server, '/api/control', { command: 'pause' });
  await post(server, '/api/control', { command: 'stop' });
  await post(server, '/api/skip', { issue: 'AHMS-6' });
  assert.strictEqual(w(), w4);
  // a refused answer must not wake anything
  assert.strictEqual((await post(server, '/api/answer', { issue: 'AHMS-77', answer: 'x' })).status, 400);
  assert.strictEqual(w(), w4);
});

test('status has a kpi block (today, week, open questions, blocked) computed from history, quality log and questions', async (t) => {
  const { server, rootDir } = await setup(t);
  const nowMs = Date.now(); // one clock read, so the duration is exact
  const nowIso = new Date(nowMs).toISOString();
  // Start at most 10 min ago but never before local midnight, so the run is always in "today".
  const startMs = Math.max(nowMs - 600000, new Date(nowMs).setHours(0, 0, 0, 0));
  appendRun(rootDir, { issue: 'AHMS-1', outcome: 'merged', startedAt: new Date(startMs).toISOString(), endedAt: nowIso });
  fs.writeFileSync(paths(rootDir).needsHuman, '## AHMS-9 \u00b7 2026-12-18\nWhich colour?\n');
  await post(server, '/api/skip', { issue: 'AHMS-6' });
  const s = await getStatusOf(server);
  assert.strictEqual(s.kpi.today.runs, 1);
  assert.strictEqual(s.kpi.today.merged, 1);
  assert.strictEqual(s.kpi.week.runs, 1);
  assert.strictEqual(s.kpi.today.avgMergeMs, nowMs - startMs);
  assert.strictEqual(s.kpi.today.reviewRounds, null);
  assert.strictEqual(s.kpi.openQuestions, 1);
  assert.strictEqual(s.kpi.blocked, 2);
});

test('/api/status includes quality log entries (newest first) and run end times', async (t) => {
  const { server, rootDir } = await setup(t);
  const p = paths(rootDir);
  fs.mkdirSync(p.stateDir, { recursive: true });
  fs.writeFileSync(p.quality,
    JSON.stringify({ at: '2026-12-19T09:00:00.000Z', issue: 'AHMS-1', check: 'Tests', result: 'fail', detail: 'x' }) + '\n' +
    JSON.stringify({ at: '2026-12-19T09:05:00.000Z', issue: 'AHMS-1', check: 'Tests', result: 'pass', detail: 'y' }) + '\n');
  appendRun(rootDir, { issue: 'AHMS-1', outcome: 'merged', startedAt: '2026-12-19T08:00:00.000Z', endedAt: '2026-12-19T09:10:00.000Z' });
  const s = JSON.parse((await request(server, { url: '/api/status' })).body);
  assert.deepStrictEqual(s.quality.map((q) => q.result), ['pass', 'fail']);
  assert.strictEqual(s.recent[0].endedAt, '2026-12-19T09:10:00.000Z');
});

const getStatusOf = async (server) => JSON.parse((await request(server, { url: '/api/status' })).body);

async function setupSlots(t, { slotCount = 2, resetImpl } = {}) {
  const rootDir = fs.mkdtempSync(path.join(os.tmpdir(), 'ahms-srv-'));
  fs.copyFileSync(path.join(__dirname, '..', 'config.example.json'), path.join(rootDir, 'config.example.json'));
  const calls = { reset: 0 };
  const controller = {
    stopNow: () => {},
    slotCount: () => slotCount,
    reset: () => { calls.reset++; if (resetImpl) resetImpl(); },
  };
  const server = createServer({ rootDir, port: 0, token: TOKEN, controller });
  t.after(() => { server.close(); fs.rmSync(rootDir, { recursive: true, force: true }); });
  await new Promise((resolve) => (server.listening ? resolve() : server.once('listening', resolve)));
  return { rootDir, server, calls };
}

const writeSlot = (rootDir, slot, files) => {
  const sp = slotPaths(rootDir, slot);
  fs.mkdirSync(sp.dir, { recursive: true });
  if (files.status) fs.writeFileSync(sp.status, JSON.stringify(files.status));
  if (files.progress) fs.writeFileSync(sp.progress, JSON.stringify(files.progress));
};
const getStatus = async (server) => JSON.parse((await request(server, { url: '/api/status' })).body);

test('reset -> 200 and the controller is called', async (t) => {
  const { server, calls } = await setupSlots(t);
  const r = await post(server, '/api/control', { command: 'reset' });
  assert.strictEqual(r.status, 200);
  assert.strictEqual(calls.reset, 1);
});

test('reset while a run is going -> 409 with a plain message', async (t) => {
  const { server, rootDir } = await setupSlots(t, { resetImpl: () => { const e = new Error('busy'); e.code = 'BUSY'; throw e; } });
  fs.writeFileSync(path.join(rootDir, 'marker.txt'), 'keep');
  const r = await post(server, '/api/control', { command: 'reset' });
  assert.strictEqual(r.status, 409);
  assert.deepStrictEqual(JSON.parse(r.body), { error: 'a run is going; stop it first' });
  assert.strictEqual(fs.readFileSync(path.join(rootDir, 'marker.txt'), 'utf8'), 'keep');
});

test('status lists one entry per slot with its own progress', async (t) => {
  const { server, rootDir } = await setupSlots(t, { slotCount: 2 });
  writeSlot(rootDir, 1, { progress: { issue: 'AHMS-1' } });
  writeSlot(rootDir, 2, { progress: { issue: 'AHMS-2' } });
  const s = await getStatus(server);
  assert.deepStrictEqual(s.slots.map((x) => x.slot), [1, 2]);
  assert.strictEqual(s.slots[0].progress.issue, 'AHMS-1');
  assert.strictEqual(s.slots[1].progress.issue, 'AHMS-2');
  assert.strictEqual(s.progress.issue, 'AHMS-1');
});

test('a higher slot still running is listed and is the default slot', async (t) => {
  const { server, rootDir } = await setupSlots(t, { slotCount: 1 });
  writeSlot(rootDir, 3, { status: { state: 'running', issue: 'AHMS-3' }, progress: { issue: 'AHMS-3' } });
  const s = await getStatus(server);
  assert.deepStrictEqual(s.slots.map((x) => x.slot), [1, 3]);
  assert.strictEqual(s.progress.issue, 'AHMS-3');
  assert.strictEqual(s.status.state, 'running');
});

test('slot log tail comes only from that slot\'s -s<n>.log', async (t) => {
  const { server, rootDir } = await setupSlots(t, { slotCount: 2 });
  const logs = paths(rootDir).logsDir;
  fs.mkdirSync(logs, { recursive: true });
  fs.writeFileSync(path.join(logs, '2026-01-01T00-00-00-s1.log'), 'one-log');
  fs.writeFileSync(path.join(logs, '2026-01-02T00-00-00-s2.log'), 'two-log');
  const s = await getStatus(server);
  assert.strictEqual(s.slots[0].logTail, 'one-log');
  assert.strictEqual(s.slots[1].logTail, 'two-log');
  assert.strictEqual(s.logTail, 'one-log');
});

test('header state is error with a "slot 2:" message when slot 2 errors', async (t) => {
  const { server, rootDir } = await setupSlots(t, { slotCount: 2 });
  setControl(rootDir, 'run');
  writeSlot(rootDir, 1, { status: { state: 'idle' } });
  writeSlot(rootDir, 2, { status: { state: 'error', message: 'boom' } });
  const s = await getStatus(server);
  assert.strictEqual(s.status.state, 'error');
  assert.strictEqual(s.status.message, 'slot 2: boom');
});

test('settings: parallelRuns 3 accepted, 4 rejected, pickTimeoutMin accepted', async (t) => {
  const { server } = await setupSlots(t);
  assert.strictEqual((await post(server, '/api/settings', { parallelRuns: 3 })).status, 200);
  assert.strictEqual((await post(server, '/api/settings', { parallelRuns: 4 })).status, 400);
  assert.strictEqual((await post(server, '/api/settings', { pickTimeoutMin: 30 })).status, 200);
});

test('header shows the shared usage-limit resume time when idle slot 1 has none', async (t) => {
  const { server, rootDir } = await setupSlots(t, { slotCount: 2 });
  setControl(rootDir, 'run');
  writeSlot(rootDir, 1, { status: { state: 'idle', usageResumeAt: null } });
  const resumeAt = new Date(Date.now() + 3600 * 1000).toISOString();
  fs.mkdirSync(path.dirname(paths(rootDir).usageWait), { recursive: true });
  fs.writeFileSync(paths(rootDir).usageWait, JSON.stringify({ resumeAt }));
  const s = await getStatus(server);
  assert.strictEqual(s.status.state, 'waiting-usage');
  assert.strictEqual(s.status.usageResumeAt, resumeAt);
});

test('GET /api/status tells the page what was asked last (control), so a pending pause or stop can be shown', async (t) => {
  const { server, rootDir } = await setup(t);
  for (const cmd of ['run', 'pause', 'stop']) {
    setControl(rootDir, cmd);
    const r = await request(server, { url: '/api/status' });
    assert.strictEqual(JSON.parse(r.body).status.control, cmd);
  }
});
