'use strict';
const test = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');

const page = fs.readFileSync(path.join(__dirname, '..', 'public', 'monitor.html'), 'utf8');
const prompt = fs.readFileSync(path.join(__dirname, '..', 'master-prompt.md'), 'utf8');
const SVG_NS = 'http://www.w3.org/2000/svg';

test('page never uses innerHTML or similar', () => {
  assert.ok(!/innerHTML|outerHTML|insertAdjacentHTML|document\.write|eval\(/.test(page));
});

test('page has no external URLs (only the SVG namespace) and no external resources', () => {
  const rest = page.split(SVG_NS).join('');
  assert.ok(!/https?:\/\//.test(rest));
  assert.ok(!/<(link|img|iframe)\b/i.test(page));
  assert.ok(!/<script[^>]*\ssrc=/i.test(page));
});

test('page is the one page: the token comes only from the __TOKEN__ placeholder and goes only in the X-Runner-Token header of POSTs', () => {
  assert.strictEqual((page.match(/__TOKEN__/g) || []).length, 1);
  assert.match(page, /var TOKEN = '__TOKEN__'/);
  assert.strictEqual((page.match(/X-Runner-Token/g) || []).length, 1);
  assert.ok(!/location\.(search|hash)|\?token|&token/.test(page), 'the token never goes in a URL');
  assert.ok(!/["'(]\/control["')]/.test(page) && !/href="\/control/.test(page), 'no separate control page any more');
});

test('page has no hard-coded duplicate button: Force stop is the only danger button', () => {
  assert.strictEqual((page.match(/'danger'/g) || []).length, 1);
  assert.ok(!/'Stop now'/.test(page));
});

test('settings form covers parallelRuns and pickTimeoutMin', () => {
  assert.match(page, /SETTING_KEYS = \[[^\]]*'parallelRuns'[^\]]*\]/);
  assert.match(page, /SETTING_KEYS = \[[^\]]*'pickTimeoutMin'[^\]]*\]/);
});

test('page polls the status API about every 2 seconds and survives render errors', () => {
  assert.match(page, /\/api\/status/);
  assert.match(page, /setInterval\(refresh, 2000\)/);
  assert.match(page, /try \{ render\(d\); \} catch/);
  assert.match(page, /Connection lost/);
});

test('page draws the 10 quality steps, the debug loop, the review-fix loop and the blocked end', () => {
  for (const s of ['Understand', 'Clarify', 'Branch', 'Plan', 'Implement', 'Debug', 'Verify', 'Document', 'Review', 'Finish']) {
    assert.ok(page.includes("'" + s + "'"), 'missing step ' + s);
  }
  assert.match(page, /Blocked/);
  assert.match(page, /MAX_ROUNDS = 5/); // review rounds shown as "round N of 5", same limit as CLAUDE.md
  assert.match(page, /' of ' \+ MAX_ROUNDS/);
  assert.match(page, /createElementNS/);
});

test('page shows quality log, activity, recent runs, questions and limits', () => {
  assert.match(page, /d\.quality/);
  assert.match(page, /renderFeed\(sel\.activity\)/); // sel = the selected slot's view of the status
  assert.match(page, /d\.recent/);
  assert.match(page, /d\.questions/);
  assert.match(page, /d\.settings/);
});

test('master prompt tells the run to append to the quality log and allows that file', () => {
  assert.match(prompt, /quality-log\.jsonl/);
  assert.match(prompt, /`quality-log\.jsonl`/);
  assert.match(prompt, /"result": "pass\|fail\|warn\|info"/);
});

test('review fixes: only whole step numbers, debug counted from this run, feed flashes only new rows', () => {
  assert.match(page, /Number\.isInteger\(n\) && n >= 1 && n <= 10/);
  assert.match(page, /Date\.parse\(q\.at\) >= runStart/);
  assert.match(page, /seen = nextSeen/); // seen keys are rebuilt each render, so the set cannot grow forever
  assert.match(page, /counts\[it\.text\]/); // feed key = text + how many times it occurred, not its position
  assert.ok(!/items\.length - i\) \+ it\.text/.test(page));
});
