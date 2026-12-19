'use strict';
const test = require('node:test');
const assert = require('node:assert');
const { computeKpi } = require('../lib/kpi');

const H = 3600000;
// "now" is 2026-12-19 12:00 local time; today starts at 00:00 local.
const now = new Date(2026, 11, 19, 12, 0, 0);
const at = (hoursAgo) => new Date(now.getTime() - hoursAgo * H).toISOString();
const run = (issue, outcome, startH, endH) => ({ issue, outcome, startedAt: at(startH), endedAt: at(endH) });
const base = (over) => ({ history: [], quality: [], questions: [], skip: [], slots: 3, running: [], now, ...over });

test('empty history: zeros, n/a for averages, no division by zero', () => {
  const k = computeKpi(base());
  for (const w of [k.today, k.week]) {
    assert.deepStrictEqual(w, { runs: 0, merged: 0, failed: 0, avgMergeMs: null, reviewRounds: null, slotUsePct: 0 });
  }
  assert.strictEqual(k.openQuestions, 0);
  assert.strictEqual(k.blocked, 0);
});

test('day start boundary: a run started before local midnight is not today but is in the week', () => {
  const justBefore = new Date(2026, 11, 18, 23, 59, 59).toISOString();
  const justAfter = new Date(2026, 11, 19, 0, 0, 0).toISOString();
  const k = computeKpi(base({ history: [
    { issue: 'AHMS-1', outcome: 'merged', startedAt: justBefore, endedAt: justAfter },
    { issue: 'AHMS-2', outcome: 'merged', startedAt: justAfter, endedAt: at(11) },
  ] }));
  assert.strictEqual(k.today.runs, 1);
  assert.strictEqual(k.week.runs, 2);
  assert.strictEqual(k.today.merged, 1);
});

test('7 day window: 7 days ago is in, just older is out', () => {
  const k = computeKpi(base({ history: [
    run('AHMS-1', 'merged', 7 * 24, 7 * 24 - 1),
    run('AHMS-2', 'merged', 7 * 24 + 0.01, 7 * 24 - 1),
  ] }));
  assert.strictEqual(k.week.runs, 1);
});

test('merged, failed and timed out are counted; other outcomes only count as runs', () => {
  const k = computeKpi(base({ history: [
    run('AHMS-1', 'merged', 5, 4), run('AHMS-2', 'failed', 4, 3), run('AHMS-3', 'timeout', 3, 2),
    run('AHMS-4', 'needs-human', 2, 1), run('AHMS-5', 'no-issue', 1, 0.9), run('AHMS-6', 'stopped', 1, 0.8),
  ] }));
  assert.strictEqual(k.today.runs, 6);
  assert.strictEqual(k.today.merged, 1);
  assert.strictEqual(k.today.failed, 2);
});

test('average time to merge is start to end of merged runs only', () => {
  const k = computeKpi(base({ history: [run('AHMS-1', 'merged', 6, 4), run('AHMS-2', 'merged', 4, 3), run('AHMS-3', 'failed', 3, 0)] }));
  assert.strictEqual(k.today.avgMergeMs, 1.5 * H);
});

test('review rounds per merged PR: highest "Review round n" of the issue inside the run; n/a when not recorded', () => {
  const q = (issue, check, h) => ({ issue, check, at: at(h), result: 'warn', detail: '' });
  const history = [run('AHMS-1', 'merged', 6, 4), run('AHMS-2', 'merged', 4, 3), run('AHMS-3', 'merged', 3, 2)];
  const quality = [
    q('AHMS-1', 'Review round 1', 5), q('AHMS-1', 'Review round 2', 4.5), q('AHMS-1', 'Tests', 5),
    q('AHMS-2', 'Review round 1', 3.5),
    q('AHMS-1', 'Review round 3', 0.5), // another run of the same issue, outside AHMS-1's merged run
  ];
  const k = computeKpi(base({ history, quality }));
  assert.strictEqual(k.today.reviewRounds, 1.5); // (2 + 1) / 2; AHMS-3 has no record and is left out
  assert.strictEqual(computeKpi(base({ history, quality: [] })).today.reviewRounds, null);
});

test('open questions and blocked issues (skip list plus open questions, no duplicates)', () => {
  const k = computeKpi(base({
    skip: ['AHMS-1', 'AHMS-2'],
    questions: [{ issue: 'AHMS-2', answer: null }, { issue: 'AHMS-3', answer: null }, { issue: 'AHMS-4', answer: 'yes' }],
  }));
  assert.strictEqual(k.openQuestions, 2);
  assert.strictEqual(k.blocked, 3);
});

test('slot use: run time over slots x elapsed time, runs clipped to the window, in-progress runs count until now', () => {
  // today = 12 h elapsed, 3 slots = 36 slot-hours; one 6 h run + one still running for 3 h = 9 h => 25%
  const k = computeKpi(base({ history: [run('AHMS-1', 'merged', 8, 2)], running: [{ startedAt: at(3) }] }));
  assert.strictEqual(k.today.slotUsePct, 25);
  // a run that started yesterday evening only counts its part after midnight
  const k2 = computeKpi(base({ history: [{ issue: 'AHMS-1', outcome: 'merged', startedAt: new Date(2026, 11, 18, 22, 0, 0).toISOString(), endedAt: new Date(2026, 11, 19, 3, 0, 0).toISOString() }], slots: 1 }));
  assert.strictEqual(k2.today.slotUsePct, 25); // 3 h of 12 h
  // never above 100
  assert.strictEqual(computeKpi(base({ slots: 1, running: [{ startedAt: at(40) }, { startedAt: at(40) }] })).today.slotUsePct, 100);
});

test('a run still in progress is not in the run counts (it has no outcome yet)', () => {
  const k = computeKpi(base({ running: [{ startedAt: at(1) }] }));
  assert.strictEqual(k.today.runs, 0);
});

test('bad history rows (missing or invalid times) are ignored', () => {
  const k = computeKpi(base({ history: [{ issue: 'AHMS-1', outcome: 'merged' }, { issue: 'AHMS-2', outcome: 'merged', startedAt: 'x', endedAt: 'y' }] }));
  assert.strictEqual(k.week.runs, 0);
});
