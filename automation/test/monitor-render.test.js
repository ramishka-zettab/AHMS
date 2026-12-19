'use strict';
// Runs the monitor page's own script against a stub DOM and fake /api/status answers,
// so what the page shows is tested, not only what its source text contains.
const test = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const html = fs.readFileSync(path.join(__dirname, '..', 'public', 'monitor.html'), 'utf8');
const script = /<script>([\s\S]*)<\/script>/.exec(html)[1];

function makeEl() {
  return {
    children: [], style: {}, className: '', textContent: '', attrs: {},
    appendChild(c) { this.children.push(c); return c; },
    replaceChildren(...c) { this.children = c; },
    setAttribute(k, v) { this.attrs[k] = v; },
  };
}

async function show(data) {
  const els = {};
  const document = {
    getElementById: (id) => (els[id] = els[id] || makeEl()),
    createElement: makeEl,
    createElementNS: makeEl,
    createTextNode: (t) => ({ textContent: String(t) }),
  };
  const fetch = () => Promise.resolve({ ok: true, json: () => Promise.resolve(data) });
  vm.runInNewContext(script, { document, fetch, setInterval() {}, Date });
  for (let i = 0; i < 5; i++) await new Promise((r) => setImmediate(r));
  return els;
}

const base = (over) => ({
  status: { state: 'idle', since: '2026-12-19T02:53:34.086Z', issue: null },
  progress: null,
  settings: { maxRunsPerDay: 500 },
  today: { runs: 1, merged: 1, blocked: 0 },
  quality: [], activity: [], questions: [], skip: [], recent: [],
  ...over,
});
const doneBars = (els) => els.bar.children.filter((c) => c.className === 'd').length;
// The flow chart node (an svg group) whose title text contains `title`; fails if there is none.
function node(els, title) {
  const g = els.flow.children.find((c) => /^n /.test(c.attrs.class || '') && c.children.some((t) => t.attrs.class === 't' && t.textContent.includes(title)));
  assert.ok(g, 'no flow chart node titled ' + title);
  return g.attrs.class.split(' ');
}

test('idle after a restart: last run comes from the run history and shows as merged', async () => {
  const els = await show(base({
    progress: { issue: 'AHMS-131', step: 10, stepName: 'Finish', reviewRound: 1 },
    recent: [{ issue: 'AHMS-131', outcome: 'merged', startedAt: '2026-12-19T02:00:00Z', endedAt: '2026-12-19T02:18:00Z' }],
  }));
  assert.strictEqual(els.key.textContent, 'AHMS-131');
  assert.strictEqual(els.ttl.textContent, 'Merged');
  assert.strictEqual(els.mStep.textContent, 'Finished \u00b7 merged into dev');
  assert.strictEqual(doneBars(els), 10);
  for (const t of ['Pick issue', 'Understand', 'Implement', 'Verify', 'Review', 'Finish', 'Merged', 'Jira Done']) {
    assert.ok(node(els, t).includes('done'), t + ' should be done');
  }
  assert.ok(!node(els, 'Blocked').includes('bad'));
});

test('idle after a needs-human run: shows that outcome and where it stopped', async () => {
  const els = await show(base({
    progress: { issue: 'AHMS-38', step: 2, stepName: 'Clarify' },
    recent: [{ issue: 'AHMS-38', outcome: 'needs-human', startedAt: '2026-12-19T03:00:00Z', endedAt: '2026-12-19T03:05:00Z' }],
  }));
  assert.strictEqual(els.ttl.textContent, 'Needs you');
  assert.strictEqual(els.mStep.textContent, '2 of 10 \u00b7 Clarify');
  assert.strictEqual(doneBars(els), 1);
  assert.ok(node(els, 'Blocked').includes('bad'), 'Blocked node should be dark');
  assert.ok(node(els, 'Understand').includes('done'));
  assert.ok(!node(els, 'Implement').includes('done'));
});

test('an outcome of a different issue in the history is not borrowed', async () => {
  const els = await show(base({
    progress: { issue: 'AHMS-9', step: 4, stepName: 'Plan' },
    recent: [{ issue: 'AHMS-131', outcome: 'merged', startedAt: '2026-12-19T02:00:00Z', endedAt: '2026-12-19T02:18:00Z' }],
  }));
  assert.strictEqual(els.key.textContent, 'AHMS-9');
  assert.strictEqual(els.ttl.textContent, 'Waiting for the next run');
});

test('status.outcome still wins over the history when the runner has it', async () => {
  const els = await show(base({
    status: { state: 'idle', issue: 'AHMS-5', outcome: 'failed' },
    progress: { issue: 'AHMS-5', step: 7, stepName: 'Verify' },
    recent: [{ issue: 'AHMS-5', outcome: 'merged', startedAt: '2026-12-19T02:00:00Z', endedAt: '2026-12-19T02:18:00Z' }],
  }));
  assert.strictEqual(els.ttl.textContent, 'Failed');
});

test('running: shows the live step and review round', async () => {
  const els = await show(base({
    status: { state: 'running', since: new Date().toISOString(), issue: 'AHMS-7', message: 'run in progress' },
    progress: { issue: 'AHMS-7', step: 9, stepName: 'Review', reviewRound: 2 },
  }));
  assert.strictEqual(els.ttl.textContent, 'Review');
  assert.strictEqual(els.mStep.textContent, '9 of 10 \u00b7 Review');
  assert.strictEqual(els.mRound.textContent, '2 of 5');
  assert.ok(node(els, 'Review').includes('now'), 'Review node should be the current step');
  assert.ok(node(els, 'Plan').includes('done'));
});

test('no data at all: draws without error', async () => {
  const els = await show(base({}));
  assert.strictEqual(els.key.textContent, 'No issue');
  assert.strictEqual(els.lost.style.display, 'none');
});
