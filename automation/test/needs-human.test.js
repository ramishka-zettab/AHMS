'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const nh = require('../lib/needs-human');
const h = require('../lib/history');
const { paths } = require('../lib/state');

function tmpRoot(t) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'ahms-nh-'));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  return dir;
}

const SAMPLE =
  'intro text\n\n' +
  '## AHMS-1 \u00b7 2026-01-02\nWhich DB?\nPostgres or MySQL?\nAnswer: Postgres\n\n' +
  '## AHMS-2 \u00b7 2026-01-03\nNeed API key location.\n\n' +
  '## bad heading\nignored\n';

test('lists open and answered questions', (t) => {
  const dir = tmpRoot(t);
  fs.writeFileSync(paths(dir).needsHuman, SAMPLE);
  assert.deepEqual(nh.listQuestions(dir), [
    { issue: 'AHMS-1', date: '2026-01-02', question: 'Which DB?\nPostgres or MySQL?', answer: 'Postgres' },
    { issue: 'AHMS-2', date: '2026-01-03', question: 'Need API key location.', answer: null },
  ]);
});

test('handles CRLF line endings', (t) => {
  const dir = tmpRoot(t);
  fs.writeFileSync(paths(dir).needsHuman, SAMPLE.replace(/\n/g, '\r\n'));
  const qs = nh.listQuestions(dir);
  assert.equal(qs[0].answer, 'Postgres');
  assert.equal(qs[0].question, 'Which DB?\nPostgres or MySQL?');
});

test('answer is written under the right issue (latest open entry)', (t) => {
  const dir = tmpRoot(t);
  const f = paths(dir).needsHuman;
  fs.writeFileSync(
    f,
    '## AHMS-1 \u00b7 2026-01-01\nOld?\nAnswer: yes\n\n' +
      '## AHMS-2 \u00b7 2026-01-02\nOther?\n\n' +
      '## AHMS-1 \u00b7 2026-01-03\nAgain?\n\n'
  );
  nh.answerQuestion(dir, 'AHMS-1', 'line one\r\nline two ');
  const qs = nh.listQuestions(dir);
  assert.equal(qs[0].answer, 'yes');
  assert.equal(qs[1].answer, null);
  assert.equal(qs[2].answer, 'line one line two');
  assert.ok(!fs.existsSync(f + '.tmp'));
});

test('answer unblocks the issue', (t) => {
  const dir = tmpRoot(t);
  fs.writeFileSync(paths(dir).needsHuman, '## AHMS-5 \u00b7 2026-01-01\nQ?\n');
  h.addSkip(dir, 'AHMS-5');
  h.queueJira(dir, 'block', 'AHMS-5');
  nh.answerQuestion(dir, 'AHMS-5', 'go');
  assert.deepEqual(h.getSkip(dir), []);
  assert.deepEqual(h.getPendingJira(dir), { block: [], unblock: ['AHMS-5'] });
});

test('missing file gives empty list and answer throws', (t) => {
  const dir = tmpRoot(t);
  assert.deepEqual(nh.listQuestions(dir), []);
  assert.throws(() => nh.answerQuestion(dir, 'AHMS-1', 'x'));
});

test('throws when no open entry or empty answer', (t) => {
  const dir = tmpRoot(t);
  fs.writeFileSync(paths(dir).needsHuman, '## AHMS-1 \u00b7 2026-01-01\nQ?\nAnswer: a\n');
  assert.throws(() => nh.answerQuestion(dir, 'AHMS-1', 'b'), /open/);
  assert.throws(() => nh.answerQuestion(dir, 'AHMS-9', 'b'));
  fs.writeFileSync(paths(dir).needsHuman, '## AHMS-1 \u00b7 2026-01-01\nQ?\n');
  assert.throws(() => nh.answerQuestion(dir, 'AHMS-1', ' \r\n '), /empty/);
});

test('an Answer line with empty text is not an answer', (t) => {
  const dir = tmpRoot(t);
  fs.writeFileSync(paths(dir).needsHuman, '## AHMS-1 \u00b7 2026-01-01\nQ?\nAnswer: \n\n## AHMS-2 \u00b7 2026-01-01\nQ2?\nAnswer:\n');
  const qs = nh.listQuestions(dir);
  assert.equal(qs[0].answer, null);
  assert.equal(qs[0].question, 'Q?');
  assert.equal(qs[1].answer, null);
  nh.answerQuestion(dir, 'AHMS-1', 'yes');
  assert.equal(nh.listQuestions(dir)[0].answer, 'yes');
});

test('answer resets the failure streak', (t) => {
  const dir = tmpRoot(t);
  fs.writeFileSync(paths(dir).needsHuman, '## AHMS-5 \u00b7 2026-01-01\nQ?\n');
  for (let i = 0; i < 3; i++) h.appendRun(dir, { issue: 'AHMS-5', outcome: 'failed', startedAt: new Date().toISOString() });
  nh.answerQuestion(dir, 'AHMS-5', 'go');
  assert.equal(h.failuresInRow(dir, 'AHMS-5'), 0);
});
