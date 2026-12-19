'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const h = require('../lib/history');
const { paths } = require('../lib/state');

function tmpRoot(t) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'ahms-history-'));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  return dir;
}

let seq = 0;
function run(dir, issue, outcome, startedAt) {
  const s = startedAt || new Date(2026, 0, 1, 10, 0, seq++).toISOString();
  h.appendRun(dir, { issue, outcome, startedAt: s, endedAt: s, log: 'x.log' });
}

test('appendRun then readHistory round-trips, oldest first', (t) => {
  const dir = tmpRoot(t);
  run(dir, 'AHMS-1', 'failed');
  run(dir, null, 'no-issue');
  const all = h.readHistory(dir);
  assert.equal(all.length, 2);
  assert.equal(all[0].issue, 'AHMS-1');
  assert.equal(all[1].outcome, 'no-issue');
});

test('readHistory skips blank and half-written lines', (t) => {
  const dir = tmpRoot(t);
  run(dir, 'AHMS-1', 'merged');
  fs.appendFileSync(paths(dir).history, '\n{"issue":"AHMS-2","outc');
  assert.equal(h.readHistory(dir).length, 1);
  assert.equal(h.readHistory(tmpRoot(t)).length, 0);
});

test('runsOn counts only same day', (t) => {
  const dir = tmpRoot(t);
  run(dir, 'AHMS-1', 'merged', new Date(2026, 4, 10, 23, 59).toISOString());
  run(dir, 'AHMS-2', 'merged', new Date(2026, 4, 11, 0, 1).toISOString());
  assert.equal(h.runsOn(dir, new Date(2026, 4, 10, 12, 0)), 1);
  assert.equal(h.runsOn(dir, new Date(2026, 4, 11, 12, 0)), 1);
  assert.equal(h.runsOn(dir, new Date(2026, 4, 12, 12, 0)), 0);
});

test('failuresInRow counts failed and timeout', (t) => {
  const dir = tmpRoot(t);
  run(dir, 'AHMS-1', 'failed');
  run(dir, 'AHMS-1', 'timeout');
  run(dir, 'AHMS-2', 'failed');
  assert.equal(h.failuresInRow(dir, 'AHMS-1'), 2);
  assert.equal(h.failuresInRow(dir, 'AHMS-2'), 1);
  assert.equal(h.failuresInRow(dir, 'AHMS-9'), 0);
});

test('merged resets the count', (t) => {
  const dir = tmpRoot(t);
  run(dir, 'AHMS-1', 'failed');
  run(dir, 'AHMS-1', 'failed');
  run(dir, 'AHMS-1', 'merged');
  assert.equal(h.failuresInRow(dir, 'AHMS-1'), 0);
  run(dir, 'AHMS-1', 'failed');
  assert.equal(h.failuresInRow(dir, 'AHMS-1'), 1);
});

test('stopped and usage-limit do not count or reset', (t) => {
  const dir = tmpRoot(t);
  run(dir, 'AHMS-1', 'failed');
  run(dir, 'AHMS-1', 'stopped');
  run(dir, 'AHMS-1', 'usage-limit');
  run(dir, 'AHMS-1', 'needs-human');
  run(dir, 'AHMS-1', 'failed');
  assert.equal(h.failuresInRow(dir, 'AHMS-1'), 2);
});

test('skip add/remove without duplicates', (t) => {
  const dir = tmpRoot(t);
  assert.deepEqual(h.getSkip(dir), []);
  h.addSkip(dir, 'AHMS-1');
  h.addSkip(dir, 'AHMS-1');
  h.addSkip(dir, 'AHMS-2');
  assert.deepEqual(h.getSkip(dir), ['AHMS-1', 'AHMS-2']);
  h.removeSkip(dir, 'AHMS-1');
  assert.deepEqual(h.getSkip(dir), ['AHMS-2']);
});

test('queueJira then getPendingJira; clear empties', (t) => {
  const dir = tmpRoot(t);
  assert.deepEqual(h.getPendingJira(dir), { block: [], unblock: [] });
  h.queueJira(dir, 'block', 'AHMS-1');
  h.queueJira(dir, 'block', 'AHMS-1');
  h.queueJira(dir, 'unblock', 'AHMS-2');
  assert.deepEqual(h.getPendingJira(dir), { block: ['AHMS-1'], unblock: ['AHMS-2'] });
  h.clearPendingJira(dir);
  assert.deepEqual(h.getPendingJira(dir), { block: [], unblock: [] });
});

test('queueJira opposite kind cancels the other; invalid kind throws', (t) => {
  const dir = tmpRoot(t);
  h.queueJira(dir, 'block', 'AHMS-1');
  h.queueJira(dir, 'unblock', 'AHMS-1');
  assert.deepEqual(h.getPendingJira(dir), { block: [], unblock: ['AHMS-1'] });
  assert.throws(() => h.queueJira(dir, 'nope', 'AHMS-1'));
});

test('removePendingJira removes only the given entries', (t) => {
  const dir = tmpRoot(t);
  h.queueJira(dir, 'block', 'AHMS-1');
  h.queueJira(dir, 'unblock', 'AHMS-2');
  h.queueJira(dir, 'unblock', 'AHMS-3');
  h.removePendingJira(dir, { block: ['AHMS-1'], unblock: ['AHMS-2'] });
  assert.deepEqual(h.getPendingJira(dir), { block: [], unblock: ['AHMS-3'] });
});

test('a reset marker breaks the failure streak but is not a run', (t) => {
  const dir = tmpRoot(t);
  const day = new Date(2026, 0, 1, 10, 0, 0);
  run(dir, 'AHMS-1', 'failed');
  run(dir, 'AHMS-1', 'failed');
  run(dir, 'AHMS-1', 'failed');
  assert.equal(h.failuresInRow(dir, 'AHMS-1'), 3);
  h.markReset(dir, 'AHMS-1', day);
  assert.equal(h.failuresInRow(dir, 'AHMS-1'), 0);
  run(dir, 'AHMS-1', 'failed');
  assert.equal(h.failuresInRow(dir, 'AHMS-1'), 1);
  assert.equal(h.runsOn(dir, day), 4);
  assert.ok(h.readHistory(dir).every((r) => r.outcome !== 'reset'));
});

test('latestOutcome returns the newest run outcome for the issue, ignoring reset markers', () => {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'hist-'));
  assert.equal(h.latestOutcome(root, 'AHMS-1'), null);
  h.appendRun(root, { issue: 'AHMS-1', outcome: 'failed', startedAt: new Date().toISOString() });
  h.appendRun(root, { issue: 'AHMS-1', outcome: 'merged', startedAt: new Date().toISOString() });
  h.markReset(root, 'AHMS-1');
  h.appendRun(root, { issue: 'AHMS-2', outcome: 'failed', startedAt: new Date().toISOString() });
  assert.equal(h.latestOutcome(root, 'AHMS-1'), 'merged');
  fs.rmSync(root, { recursive: true, force: true });
});
