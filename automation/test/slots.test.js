'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { slotPaths } = require('../lib/state');
const { createCoordinator } = require('../lib/slots');

function setup(t) {
  const rootDir = fs.mkdtempSync(path.join(os.tmpdir(), 'ahms-slots-'));
  t.after(() => fs.rmSync(rootDir, { recursive: true, force: true }));
  const clock = { ms: Date.UTC(2026, 11, 19, 10, 0, 0) };
  const coord = createCoordinator({ rootDir, now: () => new Date(clock.ms) });
  return { rootDir, clock, coord };
}

function writeSlotFile(rootDir, slot, key, data) {
  const p = slotPaths(rootDir, slot);
  fs.mkdirSync(p.dir, { recursive: true });
  fs.writeFileSync(p[key], JSON.stringify(data));
}

test('only one slot picks at a time', (t) => {
  const { coord } = setup(t);
  assert.equal(coord.tryBeginPick(1, 60000), true);
  assert.equal(coord.isPicking(1), true);
  assert.equal(coord.tryBeginPick(2, 60000), false);
  coord.endPick(1);
  assert.equal(coord.isPicking(1), false);
  assert.equal(coord.tryBeginPick(2, 60000), true);
});

test('a pick older than the timeout counts as ended', (t) => {
  const { coord, clock } = setup(t);
  assert.equal(coord.tryBeginPick(1, 60000), true);
  clock.ms += 59000;
  assert.equal(coord.tryBeginPick(2, 60000), false);
  clock.ms += 2000;
  assert.equal(coord.tryBeginPick(2, 60000), true);
});

test('takenIssues lists running other slots only, plus orphans', (t) => {
  const { rootDir, coord } = setup(t);
  writeSlotFile(rootDir, 2, 'progress', { issue: 'AHMS-5' });
  writeSlotFile(rootDir, 3, 'lastResult', { issue: 'AHMS-6' });
  writeSlotFile(rootDir, 1, 'progress', { issue: 'AHMS-1' });
  assert.deepEqual(coord.takenIssues(1), []);
  coord.setRunning(2, true);
  coord.setRunning(3, true);
  coord.setRunning(1, true);
  assert.deepEqual(coord.takenIssues(1).sort(), ['AHMS-5', 'AHMS-6']);
  coord.orphanIssues = ['AHMS-9', 'AHMS-5'];
  assert.deepEqual(coord.takenIssues(1).sort(), ['AHMS-5', 'AHMS-6', 'AHMS-9']);
  coord.orphanIssues = [];
  coord.setRunning(2, false);
  assert.deepEqual(coord.takenIssues(1), ['AHMS-6']);
});

test('anyRunning follows setRunning', (t) => {
  const { coord } = setup(t);
  assert.equal(coord.anyRunning(), false);
  coord.setRunning(2, true);
  assert.equal(coord.anyRunning(), true);
  coord.setRunning(2, false);
  assert.equal(coord.anyRunning(), false);
});

test('runningCount counts running slots', (t) => {
  const { coord } = setup(t);
  assert.equal(coord.runningCount(), 0);
  coord.setRunning(1, true);
  coord.setRunning(2, true);
  assert.equal(coord.runningCount(), 2);
  coord.setRunning(1, false);
  assert.equal(coord.runningCount(), 1);
});

test('pending Jira is held by one slot at a time', (t) => {
  const { coord } = setup(t);
  assert.equal(coord.claimPendingJira(1), true);
  assert.equal(coord.claimPendingJira(2), false);
  assert.equal(coord.claimPendingJira(1), true);
  coord.releasePendingJira(1);
  assert.equal(coord.claimPendingJira(2), true);
});

test('globalState precedence', (t) => {
  const { coord, clock } = setup(t);
  const idle = [{ slot: 1, state: 'idle', message: '' }, { slot: 2, state: 'idle', message: '' }];
  const future = new Date(clock.ms + 60000).toISOString();
  const past = new Date(clock.ms - 60000).toISOString();
  assert.deepEqual(coord.globalState({ slotStatuses: idle, control: 'run', usageResumeAt: null }), { state: 'idle', message: '' });
  assert.equal(coord.globalState({ slotStatuses: [{ slot: 1, state: 'running', message: '' }, ...idle.slice(1)], control: 'pause', usageResumeAt: future }).state, 'running');
  assert.equal(coord.globalState({ slotStatuses: idle, control: 'pause', usageResumeAt: future }).state, 'waiting-usage');
  assert.equal(coord.globalState({ slotStatuses: idle, control: 'pause', usageResumeAt: past }).state, 'paused');
  assert.equal(coord.globalState({ slotStatuses: idle, control: 'stop', usageResumeAt: null }).state, 'stopped');
  const err = [{ slot: 1, state: 'idle', message: '' }, { slot: 2, state: 'error', message: 'boom' }];
  assert.deepEqual(coord.globalState({ slotStatuses: err, control: 'run', usageResumeAt: null }), { state: 'error', message: 'slot 2: boom' });
  assert.equal(coord.globalState({ slotStatuses: err, control: 'pause', usageResumeAt: null }).state, 'paused');
});

test('globalState names an errored slot whatever state wins', (t) => {
  const { coord, clock } = setup(t);
  const future = new Date(clock.ms + 60000).toISOString();
  const err = [{ slot: 1, state: 'idle', message: '' }, { slot: 2, state: 'error', message: 'boom' }];
  const running = [{ slot: 1, state: 'running', message: '' }, err[1]];
  assert.deepEqual(coord.globalState({ slotStatuses: err, control: 'stop', usageResumeAt: null }), { state: 'stopped', message: 'slot 2: boom' });
  assert.deepEqual(coord.globalState({ slotStatuses: err, control: 'pause', usageResumeAt: null }), { state: 'paused', message: 'slot 2: boom' });
  assert.deepEqual(coord.globalState({ slotStatuses: running, control: 'run', usageResumeAt: null }), { state: 'running', message: 'slot 2: boom' });
  assert.deepEqual(coord.globalState({ slotStatuses: err, control: 'run', usageResumeAt: future }), { state: 'waiting-usage', message: 'slot 2: boom' });
});

test('holderOf names the other slot or an orphan that holds an issue, never the asking slot', (t) => {
  const { rootDir, coord } = setup(t);
  writeSlotFile(rootDir, 1, 'progress', { issue: 'AHMS-5' });
  writeSlotFile(rootDir, 2, 'progress', { issue: 'AHMS-5' });
  coord.setRunning(1, true);
  coord.setRunning(2, true);
  assert.equal(coord.holderOf('AHMS-5', 2), 1);
  assert.equal(coord.holderOf('AHMS-5', 1), 2);
  assert.equal(coord.holderOf('AHMS-6', 1), null);
  coord.orphanIssues.push('AHMS-7');
  assert.equal(coord.holderOf('AHMS-7', 1), 'orphan');
  coord.setRunning(2, false);
  assert.equal(coord.holderOf('AHMS-5', 1), null, 'a slot that is not running holds nothing');
});

test('mustYield: the slot that started later yields; a tie goes to the higher slot; an orphan is older', (t) => {
  const { clock, coord } = setup(t);
  coord.setRunning(2, true);
  clock.ms += 1000;
  coord.setRunning(1, true);
  assert.equal(coord.mustYield(1, 2), true, 'slot 1 started later than slot 2');
  assert.equal(coord.mustYield(2, 1), false, 'slot 2 started first and stays');
  clock.ms += 1000;
  coord.setRunning(3, true);
  coord.setRunning(4, true);
  assert.equal(coord.mustYield(4, 3), true, 'same start time: the higher slot yields');
  assert.equal(coord.mustYield(3, 4), false);
  assert.equal(coord.mustYield(1, 'orphan'), true);
});
