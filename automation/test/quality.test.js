'use strict';
const test = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { readQuality } = require('../lib/quality');
const { paths } = require('../lib/state');

function setup(t, lines) {
  const rootDir = fs.mkdtempSync(path.join(os.tmpdir(), 'ahms-q-'));
  t.after(() => fs.rmSync(rootDir, { recursive: true, force: true }));
  if (lines !== undefined) {
    fs.mkdirSync(paths(rootDir).stateDir, { recursive: true });
    fs.writeFileSync(paths(rootDir).quality, lines.join('\n') + '\n');
  }
  return rootDir;
}
const e = (o) => JSON.stringify({ at: '2026-12-19T09:47:00.000Z', issue: 'AHMS-1', check: 'Tests', result: 'pass', detail: 'ok', ...o });

test('missing file gives an empty list', (t) => {
  assert.deepStrictEqual(readQuality(setup(t), 50), []);
});

test('returns newest first and respects the limit', (t) => {
  const root = setup(t, [e({ check: 'A' }), e({ check: 'B' }), e({ check: 'C' })]);
  assert.deepStrictEqual(readQuality(root, 2).map((x) => x.check), ['C', 'B']);
});

test('skips half-written, non-object and check-less lines', (t) => {
  const root = setup(t, [e({ check: 'A' }), '{"at": "2026', '"text"', '[1]', e({ check: '' }), e({ check: 'B' })]);
  assert.deepStrictEqual(readQuality(root, 50).map((x) => x.check), ['B', 'A']);
});

test('unknown result becomes info; text is clipped and collapsed', (t) => {
  const root = setup(t, [e({ result: 'weird', check: 'x'.repeat(200), detail: 'a\n\n  b ' + 'y'.repeat(500) })]);
  const [q] = readQuality(root, 50);
  assert.strictEqual(q.result, 'info');
  assert.ok(q.check.length <= 61);
  assert.ok(q.detail.length <= 241);
  assert.ok(q.detail.startsWith('a b '));
});

test('keeps only the fields the page needs; bad issue and date become null', (t) => {
  const root = setup(t, [e({ issue: 'nope', at: 'not a date', secret: 'x' })]);
  const [q] = readQuality(root, 50);
  assert.deepStrictEqual(Object.keys(q).sort(), ['at', 'check', 'detail', 'issue', 'result']);
  assert.strictEqual(q.issue, null);
  assert.strictEqual(q.at, null);
});

test('reads only the end of a very large file', (t) => {
  const filler = e({ check: 'old' });
  const lines = Array.from({ length: 6000 }, () => filler);
  lines.push(e({ check: 'last' }));
  const root = setup(t, lines);
  assert.strictEqual(readQuality(root, 1)[0].check, 'last');
});
