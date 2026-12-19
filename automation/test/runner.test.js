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

async function until(fn, ms = 10000) {
  const end = Date.now() + ms;
  while (Date.now() < end) {
    const v = fn();
    if (v) return v;
    await new Promise((r) => setTimeout(r, 100));
  }
  throw new Error('timed out waiting');
}

async function start(t, mode, opts = {}) {
  const rootDir = fs.mkdtempSync(path.join(os.tmpdir(), 'ahms-run-'));
  fs.mkdirSync(path.join(rootDir, 'public'));
  fs.copyFileSync(path.join(AUTOMATION, 'config.example.json'), path.join(rootDir, 'config.example.json'));
  fs.copyFileSync(path.join(AUTOMATION, 'public', 'index.html'), path.join(rootDir, 'public', 'index.html'));
  const ok = () => Buffer.from('ok');
  if (opts.before) opts.before(rootDir);
  const r = await main({
    rootDir, port: 0, skipGitPull: true, exec: ok, ...(opts.main || {}),
    claude: { cmd: process.execPath, argsPrefix: [FAKE] },
    env: { FAKE_MODE: mode },
  });
  const port = r.server.address().port;
  t.after(async () => { await r.stop(); fs.rmSync(rootDir, { recursive: true, force: true }); });
  const page = await req(port, 'GET', '/control');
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
  await req(port, 'POST', '/api/control', token, { command: 'run' });
  await until(() => readHistory(rootDir).length === 1);
  await stop();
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
