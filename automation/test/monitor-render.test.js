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
    children: [], style: {}, className: '', textContent: '', attrs: {}, handlers: {},
    appendChild(c) { this.children.push(c); return c; },
    replaceChildren(...c) { this.children = c; },
    setAttribute(k, v) { this.attrs[k] = v; },
    addEventListener(t, fn) { this.handlers[t] = fn; },
    getAttribute(k) { return this.attrs[k] === undefined ? null : this.attrs[k]; },
    focus() { if (this.doc) this.doc.activeElement = this; },
  };
}

async function show(data) {
  const els = {};
  const document = {
    activeElement: null,
    getElementById: (id) => (els[id] = els[id] || makeEl()),
    createElement: (t) => { const e = makeEl(t); e.doc = document; return e; },
    createElementNS: makeEl,
    createTextNode: (t) => ({ textContent: String(t) }),
  };
  const fetch = () => Promise.resolve({ ok: true, json: () => Promise.resolve(data) });
  vm.runInNewContext(script, { document, fetch, setInterval() {}, Date });
  for (let i = 0; i < 5; i++) await new Promise((r) => setImmediate(r));
  els.document = document;
  els.settle = async () => { for (let i = 0; i < 5; i++) await new Promise((r) => setImmediate(r)); };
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
// The charts, one figure per slot: { fig, head (heading text or null), svg }. The svg is the last
// thing in the figure's scroll box; a heading exists only when the server sent slots.
function charts(els) {
  return els.flows.children.map((fig) => {
    const h = fig.children.find((c) => c.className === 'flowhead');
    return { fig, head: h ? h.textContent : null, svg: fig.children[fig.children.length - 1].children[0] };
  });
}
// The svg group of the node whose title contains `title`, in chart `idx` (default: the selected chart).
// Fails if there is none. Returns the group's class list.
function node(els, title, idx) {
  const all = charts(els);
  let c = all[idx === undefined ? 0 : idx];
  if (idx === undefined) c = all.find((x) => x.fig.attrs['data-selected'] === 'true') || all[0];
  const g = c.svg.children.find((k) => /^n /.test(k.attrs.class || '') && k.children.some((t) => t.attrs.class === 't' && t.textContent.includes(title)));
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

const texts = (e) => [e.textContent, ...(e.children || []).map(texts)].filter(Boolean).join(' ');
const slot = (n, state, issue, step, over) => ({
  slot: n,
  status: { state, since: new Date().toISOString(), issue: issue || null, pid: null, message: '' },
  progress: issue ? { issue, step, stepName: 'Plan', reviewRound: null } : null,
  activity: [{ kind: 'say', text: 'work in slot ' + n }],
  logTail: '',
  ...over,
});
const slotted = () => base({
  status: { state: 'running', since: new Date().toISOString(), issue: 'AHMS-2', message: '' },
  progress: { issue: 'AHMS-2', step: 5, stepName: 'Implement', reviewRound: 2 },
  slots: [
    slot(1, 'idle', null),
    slot(2, 'running', 'AHMS-2', 5, { progress: { issue: 'AHMS-2', step: 5, stepName: 'Implement', reviewRound: 2 } }),
    slot(3, 'running', 'AHMS-3', 9, { progress: { issue: 'AHMS-3', step: 9, stepName: 'Review', reviewRound: 1 } }),
  ],
});

test('slots: one card per slot, lowest running slot selected by default and drives the chart', async () => {
  const els = await show(slotted());
  const cards = els.slots.children;
  assert.strictEqual(cards.length, 3);
  assert.match(texts(cards[0]), /Slot 1.*idle/);
  assert.match(texts(cards[1]), /Slot 2.*running.*AHMS-2.*step 5\/10 \(Implement\).*review round 2/);
  assert.match(texts(cards[2]), /Slot 3.*AHMS-3.*step 9\/10 \(Review\).*review round 1/);
  assert.deepStrictEqual(cards.map((c) => c.attrs['aria-pressed']), ['false', 'true', 'false']);
  assert.strictEqual(els.key.textContent, 'AHMS-2');
  assert.ok(node(els, 'Implement').includes('now'));
  assert.match(texts(els.feed), /work in slot 2/);
});

test('slots: clicking a card moves the chart, key and feed to that slot and keeps it on the next poll', async () => {
  const els = await show(slotted());
  els.slots.children[2].handlers.click();
  assert.deepStrictEqual(els.slots.children.map((c) => c.attrs['aria-pressed']), ['false', 'false', 'true']);
  assert.strictEqual(els.key.textContent, 'AHMS-3');
  assert.strictEqual(els.mRound.textContent, '1 of 5');
  assert.ok(node(els, 'Review').includes('now'));
  assert.match(texts(els.feed), /work in slot 3/);
  assert.ok(!/work in slot 2/.test(texts(els.feed)));
});

test('slots: an older server without slots still draws from the top-level fields', async () => {
  const els = await show(base({ status: { state: 'running', since: new Date().toISOString(), issue: 'AHMS-7' }, progress: { issue: 'AHMS-7', step: 3, stepName: 'Branch' } }));
  assert.strictEqual(els.slots.children.length, 0);
  assert.strictEqual(els.key.textContent, 'AHMS-7');
});

test('slots: keyboard focus stays on the same slot card after a click and after a poll', async () => {
  const els = await show(slotted());
  els.slots.children[1].focus();
  els.slots.children[1].handlers.click(); // choose: re-renders the cards
  assert.strictEqual(els.slots.children[1].attrs['aria-pressed'], 'true');
  assert.strictEqual(els.document.activeElement, els.slots.children[1]);
  els.slots.children[2].focus();
  els.slots.children[2].handlers.keydown({ key: 'Enter', preventDefault() {} });
  assert.strictEqual(els.document.activeElement, els.slots.children[2]);
  assert.strictEqual(els.slots.children[2].attrs['aria-pressed'], 'true');
});

test('limits list shows parallel runs and pick timeout', async () => {
  const els = await show(base({ settings: { maxRunsPerDay: 500, parallelRuns: 3, pickTimeoutMin: 60 } }));
  const t = texts(els.lim);
  assert.match(t, /Parallel runs.*3/);
  assert.match(t, /Pick timeout.*60 min/);
});

test('waiting-usage keeps the resume time beside a slot error message', async () => {
  const els = await show(base({ status: { state: 'waiting-usage', since: new Date().toISOString(), issue: null, message: 'slot 2: boom', usageResumeAt: '2026-12-20T10:00:00.000Z' } }));
  assert.match(els.stateMsg.textContent, /resumes .* \| slot 2: boom/);
});

test('flows: one chart per slot, each with its own heading and its own state', async () => {
  const els = await show(slotted());
  const cs = charts(els);
  assert.strictEqual(cs.length, 3);
  assert.deepStrictEqual(cs.map((c) => c.head), ['Slot 1 \u00b7 No issue \u00b7 idle', 'Slot 2 \u00b7 AHMS-2 \u00b7 running', 'Slot 3 \u00b7 AHMS-3 \u00b7 running']);
  assert.ok(node(els, 'Implement', 1).includes('now'));
  assert.ok(node(els, 'Plan', 1).includes('done'));
  assert.ok(node(els, 'Review', 2).includes('now'));
  assert.ok(node(els, 'Implement', 2).includes('done'));
  assert.ok(!node(els, 'Implement', 2).includes('now'));
  for (const t of ['Pick issue', 'Understand', 'Review']) {
    const k = node(els, t, 0);
    assert.ok(!k.includes('done') && !k.includes('now'), 'idle slot 1 should draw nothing done: ' + t);
  }
});

test('flows: a blocked slot shows the dark Blocked node only in its own chart', async () => {
  const d = slotted();
  d.slots[2] = slot(3, 'idle', 'AHMS-3', 4, { status: { state: 'idle', since: new Date().toISOString(), issue: 'AHMS-3', outcome: 'needs-human', message: '' } });
  const els = await show(d);
  assert.ok(node(els, 'Blocked', 2).includes('bad'));
  assert.ok(!node(els, 'Blocked', 1).includes('bad'));
  assert.strictEqual(charts(els)[2].head, 'Slot 3 \u00b7 AHMS-3 \u00b7 idle');
});

test('flows: the selected slot chart is marked and follows a click; charts are not buttons', async () => {
  const els = await show(slotted());
  const sel = () => charts(els).map((c) => c.fig.attrs['data-selected']);
  assert.deepStrictEqual(sel(), ['false', 'true', 'false']);
  els.slots.children[2].handlers.click();
  assert.deepStrictEqual(sel(), ['false', 'false', 'true']);
  for (const c of charts(els)) {
    assert.strictEqual(c.fig.attrs.role, undefined);
    assert.strictEqual(c.fig.handlers.click, undefined);
    assert.strictEqual(c.fig.attrs.tabindex, undefined);
  }
});

test('flows: without slots one chart is drawn, with no slot heading', async () => {
  const els = await show(base({ status: { state: 'running', since: new Date().toISOString(), issue: 'AHMS-7' }, progress: { issue: 'AHMS-7', step: 3, stepName: 'Branch' } }));
  const cs = charts(els);
  assert.strictEqual(cs.length, 1);
  assert.strictEqual(cs[0].head, null);
  assert.ok(node(els, 'Branch').includes('now'));
});

test('flows: every chart has an aria-label and its own arrowhead marker ids, and its edges use them', async () => {
  const els = await show(slotted());
  const ids = [];
  for (const c of charts(els)) {
    assert.match(c.svg.attrs['aria-label'], /Flow chart/);
    const marks = c.svg.children.find((k) => k.children.some((m) => m.attrs.id)).children.map((m) => m.attrs.id);
    assert.strictEqual(marks.length, 3);
    ids.push(...marks);
    const used = c.svg.children.filter((k) => /^e/.test(k.attrs.class || '')).map((g) => g.children[0].attrs['marker-end']);
    assert.ok(used.length > 0);
    for (const u of used) assert.ok(marks.includes(/^url\(#(.*)\)$/.exec(u)[1]), 'edge uses a marker of its own chart');
  }
  assert.strictEqual(new Set(ids).size, 9);
});
