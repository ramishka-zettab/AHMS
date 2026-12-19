'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const state = require('../lib/state');

function tmpRoot(t) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'ahms-state-'));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  fs.copyFileSync(path.join(__dirname, '..', 'config.example.json'), path.join(dir, 'config.example.json'));
  return dir;
}

test('readJson returns fallback for missing file', (t) => {
  const dir = tmpRoot(t);
  assert.deepEqual(state.readJson(path.join(dir, 'nope.json'), { x: 1 }), { x: 1 });
});

test('readJson returns fallback for corrupt file', (t) => {
  const dir = tmpRoot(t);
  const f = path.join(dir, 'bad.json');
  fs.writeFileSync(f, '{"a":');
  assert.equal(state.readJson(f, 'fb'), 'fb');
});

test('writeJson then readJson round-trips and creates parent dir', (t) => {
  const dir = tmpRoot(t);
  const f = path.join(dir, 'sub', 'a.json');
  state.writeJson(f, { a: [1, 2], b: 'c' });
  assert.deepEqual(state.readJson(f, null), { a: [1, 2], b: 'c' });
  assert.equal(fs.existsSync(f + '.tmp'), false);
});

test('paths returns the expected locations', (t) => {
  const dir = tmpRoot(t);
  const p = state.paths(dir);
  assert.equal(p.stateDir, path.join(dir, 'state'));
  assert.equal(p.logsDir, path.join(dir, 'state', 'logs'));
  assert.equal(p.needsHuman, path.join(dir, 'needs-human.md'));
  assert.equal(p.lock, path.join(dir, 'state', 'runner.lock'));
  assert.equal(p.history, path.join(dir, 'state', 'history.jsonl'));
  assert.equal(p.lastResult, path.join(dir, 'state', 'last-result.json'));
  assert.equal(p.pendingJira, path.join(dir, 'state', 'pending-jira.json'));
  for (const k of ['control', 'status', 'progress', 'settings', 'skip', 'owned']) {
    assert.equal(p[k], path.join(dir, 'state', k + '.json'));
  }
});

test('loadSettings uses defaults', (t) => {
  const s = state.loadSettings(tmpRoot(t));
  assert.equal(s.runTimeoutMin, 120);
  assert.equal(s.maxRunsPerDay, 20);
  assert.equal(s.maxFailuresInRow, 3);
  assert.equal(s.usageWaitMin, 30);
  assert.equal(s.sleepAfterRunMin, 2);
  assert.equal(s.sleepNoIssueMin, 30);
  assert.equal(s.model, 'claude-opus-5-5');
  assert.equal(s.port, 4317);
  assert.equal(s.claudeCmd, 'claude');
});

test('loadSettings applies state/settings.json override', (t) => {
  const dir = tmpRoot(t);
  state.writeJson(state.paths(dir).settings, { maxRunsPerDay: 5, model: 'm' });
  const s = state.loadSettings(dir);
  assert.equal(s.maxRunsPerDay, 5);
  assert.equal(s.model, 'm');
  assert.equal(s.runTimeoutMin, 120);
});

test('getControl defaults to stop; setControl persists', (t) => {
  const dir = tmpRoot(t);
  assert.equal(state.getControl(dir), 'stop');
  state.setControl(dir, 'run');
  assert.equal(state.getControl(dir), 'run');
  state.setControl(dir, 'pause');
  assert.equal(state.getControl(dir), 'pause');
});

test('setControl rejects invalid commands; getControl ignores bad stored value', (t) => {
  const dir = tmpRoot(t);
  assert.throws(() => state.setControl(dir, 'explode'));
  state.writeJson(state.paths(dir).control, { cmd: 'explode' });
  assert.equal(state.getControl(dir), 'stop');
});

test('slotPaths and usageWait locations', (t) => {
  const dir = tmpRoot(t);
  assert.equal(state.slotPaths(dir, 2).progress, path.join(dir, 'state', 'slots', '2', 'progress.json'));
  const sp = state.slotPaths(dir, 1);
  assert.equal(sp.dir, path.join(dir, 'state', 'slots', '1'));
  assert.equal(sp.status, path.join(sp.dir, 'status.json'));
  assert.equal(sp.lastResult, path.join(sp.dir, 'last-result.json'));
  const p = state.paths(dir);
  assert.equal(p.slotsDir, path.join(dir, 'state', 'slots'));
  assert.equal(p.usageWait, path.join(dir, 'state', 'usage-wait.json'));
  assert.equal(state.MAX_SLOTS, 3);
  assert.equal(state.SETTING_MAX.parallelRuns, 3);
  assert.equal(state.SETTING_MAX.pickTimeoutMin, 60);
});

test('migrateSingleSlot moves old files into slot 1 once', (t) => {
  const dir = tmpRoot(t);
  const p = state.paths(dir);
  state.writeJson(p.status, { a: 1 });
  state.writeJson(p.progress, { b: 2 });
  assert.equal(state.migrateSingleSlot(dir), true);
  const s1 = state.slotPaths(dir, 1);
  assert.deepEqual(state.readJson(s1.status, null), { a: 1 });
  assert.deepEqual(state.readJson(s1.progress, null), { b: 2 });
  assert.equal(fs.existsSync(p.status), false);
  assert.equal(fs.existsSync(p.progress), false);
  assert.equal(state.migrateSingleSlot(dir), false);
});

test('migrateSingleSlot leaves old files when slot 1 already exists', (t) => {
  const dir = tmpRoot(t);
  const p = state.paths(dir);
  state.writeJson(p.status, { a: 1 });
  fs.mkdirSync(state.slotPaths(dir, 1).dir, { recursive: true });
  assert.equal(state.migrateSingleSlot(dir), false);
  assert.equal(fs.existsSync(p.status), true);
});

test('loadSettings default parallelRuns and pickTimeoutMin', (t) => {
  const s = state.loadSettings(tmpRoot(t));
  assert.equal(s.parallelRuns, 3);
  assert.equal(s.pickTimeoutMin, 10);
});
