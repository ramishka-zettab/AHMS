'use strict';
const test = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const http = require('node:http');
const { main } = require('../runner');
const { paths, slotPaths } = require('../lib/state');
const { readHistory } = require('../lib/history');

const AUTOMATION = path.join(__dirname, '..');
const FAKE = path.join(__dirname, 'fake-claude.js');

function req(port, method, url, token, body) {
  const payload = body ? JSON.stringify(body) : undefined;
  const headers = { Host: `127.0.0.1:${port}` };
  if (token) headers['X-Runner-Token'] = token;
  if (payload) headers['Content-Length'] = Buffer.byteLength(payload);
  return new Promise((resolve, reject) => {
    const r = http.request({ host: '127.0.0.1', port, method, path: url, headers }, (res) => {
      let d = '';
      res.on('data', (c) => (d += c));
      res.on('end', () => resolve({ status: res.statusCode, body: d }));
    });
    r.on('error', reject);
    if (payload) r.write(payload);
    r.end();
  });
}

// 30 s: process start and file writes on this PC can stall for many seconds under load
// (for example virus scanning while another runner works). Passing runs do not wait longer.
async function until(fn, ms = 30000) {
  const end = Date.now() + ms;
  while (Date.now() < end) {
    const v = fn();
    if (v) return v;
    await new Promise((r) => setTimeout(r, 100));
  }
  const last = fn(); // the event loop may have been blocked past the deadline
  if (last) return last;
  throw new Error('timed out waiting');
}

async function start(t, mode, opts = {}) {
  const rootDir = fs.mkdtempSync(path.join(os.tmpdir(), 'ahms-run-'));
  fs.mkdirSync(path.join(rootDir, 'public'));
  fs.copyFileSync(path.join(AUTOMATION, 'config.example.json'), path.join(rootDir, 'config.example.json'));
  fs.copyFileSync(path.join(AUTOMATION, 'public', 'monitor.html'), path.join(rootDir, 'public', 'monitor.html'));
  const ok = () => Buffer.from('ok');
  if (opts.before) opts.before(rootDir);
  const r = await main({
    rootDir, port: 0, skipGitPull: true, exec: ok, cleanupWorktrees: () => {}, ...(opts.main || {}),
    claude: { cmd: process.execPath, argsPrefix: [FAKE] },
    env: { FAKE_MODE: mode },
  });
  const port = r.server.address().port;
  t.after(async () => { await r.stop(); fs.rmSync(rootDir, { recursive: true, force: true }); });
  const page = await req(port, 'GET', '/');
  const token = /[0-9a-f]{48}/.exec(page.body)[0];
  return { rootDir, port, token, ...r };
}

test('runs one no-issue pass after Start, then Stop leaves no lock and closes the server', async (t) => {
  const { rootDir, port, token, server, stop } = await start(t, 'no-issue');
  assert.strictEqual((await req(port, 'POST', '/api/control', token, { command: 'run' })).status, 200);
  await until(() => readHistory(rootDir).length === 1);
  assert.strictEqual(readHistory(rootDir)[0].outcome, 'no-issue');
  await req(port, 'POST', '/api/control', token, { command: 'stop' });
  await stop();
  assert.strictEqual(fs.existsSync(paths(rootDir).lock), false);
  assert.strictEqual(server.listening, false);
  assert.strictEqual(readHistory(rootDir).length, 1);
});

test('stop-now kills a hanging run and records it as stopped', async (t) => {
  const { rootDir, port, token, stop } = await start(t, 'hang');
  await req(port, 'POST', '/api/control', token, { command: 'run' });
  const pid = await until(() => { try { return JSON.parse(fs.readFileSync(slotPaths(rootDir, 1).status, "utf8")).pid; } catch { return null; } });
  await req(port, 'POST', '/api/control', token, { command: 'stop-now' });
  await until(() => readHistory(rootDir).length === 1);
  assert.strictEqual(readHistory(rootDir)[0].outcome, 'stopped');
  assert.throws(() => process.kill(pid, 0));
  await stop();
});

const readStatus = (rootDir) => { try { return JSON.parse(fs.readFileSync(slotPaths(rootDir, 1).status, 'utf8')); } catch { return {}; } };
const writeState = (rootDir, name, value) => {
  fs.mkdirSync(paths(rootDir).stateDir, { recursive: true });
  fs.writeFileSync(path.join(paths(rootDir).stateDir, name), JSON.stringify(value));
};

test('Stop pressed during a run shows stopped soon after the run ends, not after the long sleep', async (t) => {
  const { rootDir, port, token, stop } = await start(t, 'hang', {
    before: (dir) => writeState(dir, 'settings.json', { runTimeoutMin: 0.03 }),
  });
  await req(port, 'POST', '/api/control', token, { command: 'run' });
  await until(() => readStatus(rootDir).state === 'running');
  await req(port, 'POST', '/api/control', token, { command: 'stop' });
  await until(() => readHistory(rootDir).length === 1);
  await until(() => readStatus(rootDir).state === 'stopped', 3000);
  assert.strictEqual(readHistory(rootDir)[0].outcome, 'timeout');
  await stop();
});

test('a stale lock (reused pid) is removed at startup so runs are not stalled', async (t) => {
  const { rootDir, port, token, stop } = await start(t, 'no-issue', {
    before: (dir) => { fs.mkdirSync(paths(dir).stateDir, { recursive: true }); fs.writeFileSync(paths(dir).lock, String(process.ppid)); },
  });
  // A pid-only lock (previous runner version) is stale: it is replaced by this runner's "<pid> <port>".
  assert.strictEqual(fs.readFileSync(paths(rootDir).lock, 'utf8'), `${process.pid} ${port}`);
  await req(port, 'POST', '/api/control', token, { command: 'run' });
  await until(() => readHistory(rootDir).length === 1);
  await stop();
});

test('a lock naming a live pid whose port does not answer is stale, so the runner starts', async (t) => {
  const probe = http.createServer();
  await new Promise((r) => probe.listen(0, '127.0.0.1', r));
  const deadPort = probe.address().port;
  await new Promise((r) => probe.close(r));
  const { rootDir, port } = await start(t, 'no-issue', {
    before: (dir) => { fs.mkdirSync(paths(dir).stateDir, { recursive: true }); fs.writeFileSync(paths(dir).lock, `${process.ppid} ${deadPort}`); },
  });
  assert.strictEqual(fs.readFileSync(paths(rootDir).lock, 'utf8'), `${process.pid} ${port}`);
});

test('a still-running Claude from the previous runner blocks new runs until Start or until it is gone', async (t) => {
  let alive = true;
  const { rootDir, stop } = await start(t, 'no-issue', {
    before: (dir) => writeState(dir, 'status.json', { state: 'running', pid: 424242, issue: 'AHMS-1' }),
    main: { isAlive: (pid) => pid === 424242 && alive },
  });
  const st = readStatus(rootDir);
  assert.strictEqual(st.state, 'error');
  assert.match(st.message, /previous Claude run \(pid 424242\) still running/);
  assert.match(st.message, /status\.json/);
  assert.ok(!st.issue, 'an orphan error must not look like a last run');
  assert.strictEqual(JSON.parse(fs.readFileSync(paths(rootDir).control, 'utf8')).cmd, 'stop');
  await new Promise((r) => setTimeout(r, 1500));
  assert.strictEqual(readHistory(rootDir).length, 0);
  assert.strictEqual(readStatus(rootDir).state, 'error');
  alive = false;
  await stop();
});

test('pressing Start overrides an orphan check whose pid may have been reused', async (t) => {
  const { rootDir, port, token, stop } = await start(t, 'no-issue', {
    before: (dir) => writeState(dir, 'status.json', { state: 'running', pid: 424242, issue: 'AHMS-1' }),
    main: { isAlive: (pid) => pid === 424242 },
  });
  assert.strictEqual(readStatus(rootDir).state, 'error');
  await req(port, 'POST', '/api/control', token, { command: 'run' });
  await until(() => readHistory(rootDir).length === 1);
  assert.notStrictEqual(readStatus(rootDir).state, 'error');
  await stop();
});

const readSlotStatus = (rootDir, slot) => { try { return JSON.parse(fs.readFileSync(slotPaths(rootDir, slot).status, 'utf8')); } catch { return {}; } };
const envForSlot = (slot) => ({ FAKE_ISSUE: `AHMS-${slot}0` });

test('with parallelRuns 2 both slots run at once and Stop now stops both', async (t) => {
  const { rootDir, port, token, stop } = await start(t, 'hang', {
    before: (dir) => writeState(dir, 'settings.json', { parallelRuns: 2 }),
    main: { envForSlot },
  });
  await req(port, 'POST', '/api/control', token, { command: 'run' });
  await until(() => readSlotStatus(rootDir, 1).state === 'running' && readSlotStatus(rootDir, 2).state === 'running', 15000);
  const pids = [1, 2].map((s) => readSlotStatus(rootDir, s).pid);
  assert.notStrictEqual(pids[0], pids[1]);
  await req(port, 'POST', '/api/control', token, { command: 'stop-now' });
  await until(() => readHistory(rootDir).length === 2, 15000);
  assert.deepStrictEqual(readHistory(rootDir).map((r) => r.outcome), ['stopped', 'stopped']);
  pids.forEach((pid) => assert.throws(() => process.kill(pid, 0)));
  await stop();
});

test('lowering parallelRuns never kills a running slot; that slot starts no new run afterwards', async (t) => {
  const { rootDir, port, token, stop } = await start(t, 'hang', {
    before: (dir) => writeState(dir, 'settings.json', { parallelRuns: 2 }),
    main: { envForSlot },
  });
  await req(port, 'POST', '/api/control', token, { command: 'run' });
  await until(() => readSlotStatus(rootDir, 1).state === 'running' && readSlotStatus(rootDir, 2).state === 'running', 15000);
  const pid2 = readSlotStatus(rootDir, 2).pid;
  writeState(rootDir, 'settings.json', { parallelRuns: 1 });
  await new Promise((r) => setTimeout(r, 2000));
  assert.doesNotThrow(() => process.kill(pid2, 0), 'slot 2 run must still be alive');
  process.kill(pid2);
  await until(() => readHistory(rootDir).length === 1, 15000);
  await new Promise((r) => setTimeout(r, 2500));
  assert.strictEqual(readHistory(rootDir).length, 1, 'slot 2 must not start another run');
  assert.notStrictEqual(readSlotStatus(rootDir, 2).state, 'running');
  await req(port, 'POST', '/api/control', token, { command: 'stop-now' });
  await stop();
});

test('runner.lock holds this process pid while running and is gone after stop()', async (t) => {
  const { rootDir, stop } = await start(t, 'no-issue');
  assert.match(fs.readFileSync(paths(rootDir).lock, 'utf8'), new RegExp(`^${process.pid} \\d+$`));
  await stop();
  assert.strictEqual(fs.existsSync(paths(rootDir).lock), false);
});

test('an old state/status.json with a live orphan pid is moved to slot 1 and blocks every slot until Start', async (t) => {
  const { rootDir, stop } = await start(t, 'no-issue', {
    before: (dir) => writeState(dir, 'status.json', { state: 'running', pid: 424242, issue: 'AHMS-1' }),
    main: { isAlive: (pid) => pid === 424242 },
  });
  assert.strictEqual(fs.existsSync(path.join(paths(rootDir).stateDir, 'status.json')), false);
  assert.strictEqual(readSlotStatus(rootDir, 1).state, 'error');
  await new Promise((r) => setTimeout(r, 1500));
  assert.strictEqual(readHistory(rootDir).length, 0);
  assert.strictEqual(readSlotStatus(rootDir, 2).state, undefined);
  await stop();
});

test('reset is refused with BUSY while a run is going', async (t) => {
  const { rootDir, port, token, controller, stop } = await start(t, 'hang');
  await req(port, 'POST', '/api/control', token, { command: 'run' });
  await until(() => readSlotStatus(rootDir, 1).state === 'running');
  assert.throws(() => controller.reset(), (e) => e.code === 'BUSY');
  await req(port, 'POST', '/api/control', token, { command: 'stop-now' });
  await until(() => readHistory(rootDir).length === 1);
  await stop();
});

test('reset when idle clears errors, progress, usage wait and the orphan flag, and keeps the rest', async (t) => {
  const { appendRun } = require('../lib/history');
  const { rootDir, controller, stop } = await start(t, 'no-issue', {
    before: (dir) => {
      const sp = slotPaths(dir, 1);
      fs.mkdirSync(sp.dir, { recursive: true });
      fs.writeFileSync(sp.status, JSON.stringify({ state: 'error', issue: 'AHMS-7', message: 'boom' }));
      fs.writeFileSync(sp.progress, '{"issue":"AHMS-7"}');
      fs.writeFileSync(sp.lastResult, '{"issue":"AHMS-7","outcome":"failed"}');
      writeState(dir, 'usage-wait.json', { resumeAt: '2999-01-01T00:00:00Z' });
      writeState(dir, 'owned.json', { 'AHMS-7': 1 });
      writeState(dir, 'skip.json', ['AHMS-9']);
      writeState(dir, 'pending-jira.json', [{ title: 'x' }]);
      fs.writeFileSync(path.join(dir, 'needs-human.md'), 'keep');
      appendRun(dir, { issue: 'AHMS-7', outcome: 'failed', startedAt: new Date().toISOString() });
      appendRun(dir, { issue: 'AHMS-8', outcome: 'merged', startedAt: new Date().toISOString() });
    },
  });
  const sd = paths(rootDir).stateDir;
  const before = (n) => fs.readFileSync(path.join(sd, n), 'utf8');
  const kept = ['owned.json', 'skip.json', 'pending-jira.json'].map(before);
  controller.reset();
  const st = readSlotStatus(rootDir, 1);
  assert.strictEqual(st.state, 'stopped');
  assert.ok(!st.issue);
  assert.strictEqual(fs.existsSync(slotPaths(rootDir, 1).progress), false);
  assert.strictEqual(fs.existsSync(slotPaths(rootDir, 1).lastResult), false);
  assert.strictEqual(fs.existsSync(path.join(sd, 'usage-wait.json')), false);
  assert.deepStrictEqual(['owned.json', 'skip.json', 'pending-jira.json'].map(before), kept);
  assert.strictEqual(fs.readFileSync(path.join(rootDir, 'needs-human.md'), 'utf8'), 'keep');
  assert.strictEqual(JSON.parse(before('control.json')).cmd, 'stop');
  const lines = before('history.jsonl').trim().split('\n').map((l) => JSON.parse(l));
  assert.strictEqual(lines.length, 3);
  assert.deepStrictEqual(lines[2].issue, 'AHMS-7');
  assert.strictEqual(lines[2].outcome, 'reset');
  assert.strictEqual(readHistory(rootDir).length, 2);
  await stop();
});

test('reset clears the orphan check of a dead orphan so a later Start runs and no orphan issue stays reserved', async (t) => {
  let alive = true;
  const { rootDir, port, token, controller, coord, stop } = await start(t, 'no-issue', {
    before: (dir) => {
      const sp = slotPaths(dir, 1);
      fs.mkdirSync(sp.dir, { recursive: true });
      fs.writeFileSync(sp.status, JSON.stringify({ state: 'running', pid: 424242, issue: 'AHMS-1' }));
    },
    main: { isAlive: (pid) => pid === 424242 && alive },
  });
  assert.deepStrictEqual(coord.orphanIssues, ['AHMS-1']);
  alive = false;
  controller.reset();
  assert.deepStrictEqual(coord.orphanIssues, []);
  assert.strictEqual(readSlotStatus(rootDir, 1).state, 'stopped');
  await req(port, 'POST', '/api/control', token, { command: 'run' });
  await until(() => readHistory(rootDir).length === 1);
  await stop();
});

test('reset is refused with BUSY while an orphan Claude run is still alive, and keeps its state', async (t) => {
  const { rootDir, controller, coord, stop } = await start(t, 'no-issue', {
    before: (dir) => {
      const sp = slotPaths(dir, 1);
      fs.mkdirSync(sp.dir, { recursive: true });
      fs.writeFileSync(sp.status, JSON.stringify({ state: 'running', pid: 424242, issue: 'AHMS-1' }));
    },
    main: { isAlive: (pid) => pid === 424242 },
  });
  assert.throws(() => controller.reset(), (e) => e.code === 'BUSY' && /a run is going; stop it first/.test(e.message));
  assert.deepStrictEqual(coord.orphanIssues, ['AHMS-1']);
  assert.strictEqual(readSlotStatus(rootDir, 1).state, 'error');
  await stop();
});

test('a second runner on the same folder is refused while the first answers, and the first keeps its lock', async (t) => {
  const a = await start(t, 'no-issue');
  assert.strictEqual(fs.readFileSync(paths(a.rootDir).lock, 'utf8'), `${process.pid} ${a.port}`);
  // Both runners live in this test process, so present A's lock as held by another live pid (the parent).
  const lockBefore = `${process.ppid} ${a.port}`;
  fs.writeFileSync(paths(a.rootDir).lock, lockBefore);
  await assert.rejects(
    main({ rootDir: a.rootDir, port: 0, skipGitPull: true, exec: () => Buffer.from('ok'), claude: { cmd: process.execPath, argsPrefix: [FAKE] } }),
    new RegExp(`another runner \\(pid ${process.ppid}\\) is already using this folder on port ${a.port}`));
  assert.strictEqual(fs.readFileSync(paths(a.rootDir).lock, 'utf8'), lockBefore);
  assert.strictEqual((await req(a.port, 'GET', '/api/status')).status, 200);
});

// ---- wake (AHMS-236): a sleeping slot wakes at once, without a restart ----
const oneSlot = (dir) => writeState(dir, 'settings.json', { parallelRuns: 1, sleepNoIssueMin: 30 });
const runs = (rootDir) => readHistory(rootDir).length;

test('wake: after a pass the slot sleeps with nextCheckAt set; Start while already running wakes it', async (t) => {
  const { rootDir, port, token, stop } = await start(t, 'no-issue', { before: oneSlot });
  await req(port, 'POST', '/api/control', token, { command: 'run' });
  await until(() => runs(rootDir) === 1);
  const st = await until(() => { const s = readSlotStatus(rootDir, 1); return s.nextCheckAt ? s : null; });
  const inMin = (Date.parse(st.nextCheckAt) - Date.now()) / 60000;
  assert.ok(inMin > 28 && inMin <= 30, `nextCheckAt should be about 30 min ahead, was ${inMin}`);
  await new Promise((r) => setTimeout(r, 1500));
  assert.strictEqual(runs(rootDir), 1, 'sleeping slot must not run by itself');
  await req(port, 'POST', '/api/control', token, { command: 'run' }); // already run: only a wake
  await until(() => runs(rootDir) === 2);
  await stop();
});

test('wake: answering a question wakes the sleeping slot', async (t) => {
  const { rootDir, port, token, stop } = await start(t, 'no-issue', { before: oneSlot });
  fs.writeFileSync(paths(rootDir).needsHuman, '## AHMS-9 \u00b7 2026-12-18\nWhich colour?\n');
  await req(port, 'POST', '/api/control', token, { command: 'run' });
  await until(() => runs(rootDir) === 1);
  await until(() => readSlotStatus(rootDir, 1).nextCheckAt);
  assert.strictEqual((await req(port, 'POST', '/api/answer', token, { issue: 'AHMS-9', answer: 'blue' })).status, 200);
  await until(() => runs(rootDir) === 2);
  await stop();
});

test('wake: Retry wakes the sleeping slot', async (t) => {
  const { rootDir, port, token, stop } = await start(t, 'no-issue', { before: oneSlot });
  await req(port, 'POST', '/api/control', token, { command: 'run' });
  await until(() => runs(rootDir) === 1);
  await until(() => readSlotStatus(rootDir, 1).nextCheckAt);
  assert.strictEqual((await req(port, 'POST', '/api/retry', token, { issue: 'AHMS-5' })).status, 200);
  await until(() => runs(rootDir) === 2);
  await stop();
});

test('wake: with parallelRuns 2 one press wakes every sleeping slot', async (t) => {
  const { rootDir, port, token, stop } = await start(t, 'no-issue', {
    before: (dir) => writeState(dir, 'settings.json', { parallelRuns: 2, sleepNoIssueMin: 30 }),
    main: { envForSlot },
  });
  await req(port, 'POST', '/api/control', token, { command: 'run' });
  await until(() => runs(rootDir) === 2);
  await until(() => readSlotStatus(rootDir, 1).nextCheckAt && readSlotStatus(rootDir, 2).nextCheckAt);
  await req(port, 'POST', '/api/control', token, { command: 'run' });
  await until(() => runs(rootDir) === 4);
  await stop();
});

test('wake: an answer while Paused does not start a run', async (t) => {
  const { rootDir, port, token, stop } = await start(t, 'no-issue', { before: oneSlot });
  fs.writeFileSync(paths(rootDir).needsHuman, '## AHMS-9 \u00b7 2026-12-18\nWhich colour?\n');
  await req(port, 'POST', '/api/control', token, { command: 'run' });
  await until(() => runs(rootDir) === 1);
  await until(() => readSlotStatus(rootDir, 1).nextCheckAt);
  await req(port, 'POST', '/api/control', token, { command: 'pause' });
  await until(() => readSlotStatus(rootDir, 1).state === 'paused', 5000);
  await req(port, 'POST', '/api/answer', token, { issue: 'AHMS-9', answer: 'blue' });
  await req(port, 'POST', '/api/control', token, { command: 'pause' });
  await new Promise((r) => setTimeout(r, 2500));
  assert.strictEqual(runs(rootDir), 1, 'a paused runner must not run on an answer');
  assert.strictEqual(readSlotStatus(rootDir, 1).state, 'paused');
  await stop();
});

test('wake: Start does not skip the usage-limit wait', async (t) => {
  const { rootDir, port, token, stop } = await start(t, 'no-issue', {
    before: (dir) => { oneSlot(dir); writeState(dir, 'usage-wait.json', { resumeAt: new Date(Date.now() + 3600000).toISOString() }); },
  });
  await req(port, 'POST', '/api/control', token, { command: 'run' });
  await until(() => readSlotStatus(rootDir, 1).state === 'waiting-usage');
  await req(port, 'POST', '/api/control', token, { command: 'run' });
  await new Promise((r) => setTimeout(r, 2500));
  assert.strictEqual(runs(rootDir), 0);
  assert.strictEqual(readSlotStatus(rootDir, 1).state, 'waiting-usage');
  await stop();
});

test('worktree cleanup runs at startup and after a merged pass, with the runs folder and history lookup', async (t) => {
  const calls = [];
  const cleanupWorktrees = (a) => { calls.push(a); };
  const { rootDir, port, token, stop } = await start(t, 'merged', { main: { cleanupWorktrees } });
  assert.strictEqual(calls.length, 1);
  assert.strictEqual(path.basename(calls[0].runsDir), 'ahms-runs');
  assert.strictEqual(calls[0].runnerDir, path.dirname(rootDir));
  await req(port, 'POST', '/api/control', token, { command: 'run' });
  await until(() => readHistory(rootDir).length === 1);
  await until(() => calls.length >= 2);
  assert.strictEqual(calls[calls.length - 1].latestOutcome('AHMS-1'), 'merged');
  await stop();
});

test('an error thrown by worktree cleanup never stops the runner', async (t) => {
  const { rootDir, port, token, stop } = await start(t, 'merged', { main: { cleanupWorktrees: () => { throw new Error('boom'); } } });
  await req(port, 'POST', '/api/control', token, { command: 'run' });
  await until(() => readHistory(rootDir).length === 1);
  assert.strictEqual(readHistory(rootDir)[0].outcome, 'merged');
  await stop();
});
