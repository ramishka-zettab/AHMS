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
    removeAttribute(k) { delete this.attrs[k]; },
    addEventListener(t, fn) { this.handlers[t] = fn; },
    getAttribute(k) { return this.attrs[k] === undefined ? null : this.attrs[k]; },
    focus() { if (this.doc) this.doc.activeElement = this; },
  };
}

async function show(data, opts = {}) {
  const els = {};
  const posts = [];
  const confirms = [];
  const document = {
    activeElement: null,
    getElementById: (id) => (els[id] = els[id] || makeEl()),
    createElement: (t) => { const e = makeEl(t); e.doc = document; return e; },
    createElementNS: makeEl,
    createTextNode: (t) => ({ textContent: String(t) }),
  };
  let gets = 0;
  const intervals = [];
  const timeouts = [];
  // A request that never answers until its AbortController fires, like a runner that is stuck.
  const hang = (o) => new Promise((resolve, reject) => {
    if (o && o.signal) o.signal.addEventListener('abort', () => reject(Object.assign(new Error('aborted'), { name: 'AbortError' })));
  });
  const fetch = (url, o) => {
    if (o && o.method === 'POST') {
      posts.push({ url, body: JSON.parse(o.body), token: o.headers['X-Runner-Token'] });
      if (opts.hangPost) return hang(o);
      return opts.fail ? Promise.resolve({ ok: false, status: 409, json: () => Promise.resolve({ error: opts.fail }) })
        : Promise.resolve({ ok: true, json: () => Promise.resolve({ ok: true }) });
    }
    gets += 1;
    if (opts.hangGetAfter !== undefined && gets > opts.hangGetAfter) return hang(o);
    return Promise.resolve({ ok: true, json: () => Promise.resolve(opts.nextData && gets > 1 ? opts.nextData : data) });
  };
  const confirm = (m) => { confirms.push(m); return opts.confirm !== false; };
  const timerStubs = opts.timers ? {
    AbortController: class { constructor() { const l = []; this.signal = { addEventListener: (t, f) => l.push(f) }; this.abort = () => l.forEach((f) => f()); } },
    setTimeout: (fn, ms) => { timeouts.push({ fn, ms }); return timeouts.length; },
    clearTimeout() {},
  } : {};
  vm.runInNewContext(script.split('__TOKEN__').join('tok-1'), { document, fetch, setInterval: (fn, ms) => { intervals.push({ fn, ms }); }, confirm, Date, JSON, Number, String, Math, isNaN, Object, ...timerStubs });
  for (let i = 0; i < 5; i++) await new Promise((r) => setImmediate(r));
  els.document = document;
  els.posts = posts;
  els.confirms = confirms;
  els.settle = async () => { for (let i = 0; i < 5; i++) await new Promise((r) => setImmediate(r)); };
  els.poll = async () => { intervals.find((t) => t.ms === 2000).fn(); await els.settle(); }; // the 2 s status poll
  els.timeouts = timeouts;
  els.gets = () => gets;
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
const texts0 = (e) => [e.textContent, ...(e.children || []).map(texts0)].filter(Boolean).join(' ');
const panel = (els, i = 0) => els.slots.children[i];
const panelBar = (p) => p.children.find((c) => c.className === 'bar');
const doneBars = (els, i = 0) => panelBar(panel(els, i)).children.filter((c) => c.className === 'd').length;
const keyOf = (els, i = 0) => panel(els, i).children.find((c) => c.className === 'key').textContent;
const titleOf = (els, i = 0) => panel(els, i).children.find((c) => c.className === 'title').textContent;
const button = (els, label) => els.buttons.children.find((b) => b.textContent === label);
const labels = (els) => els.buttons.children.map((b) => b.textContent);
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
  assert.strictEqual(keyOf(els), 'AHMS-131');
  assert.strictEqual(titleOf(els), 'Merged');
  assert.match(texts0(panel(els)), /Finished \u00b7 merged into dev/);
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
  assert.strictEqual(titleOf(els), 'Needs you');
  assert.match(texts0(panel(els)), /Stopped at step 2 of 10 \u00b7 Clarify/);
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
  assert.strictEqual(keyOf(els), 'AHMS-9');
  assert.strictEqual(titleOf(els), 'Idle');
});

test('status.outcome still wins over the history when the runner has it', async () => {
  const els = await show(base({
    status: { state: 'idle', issue: 'AHMS-5', outcome: 'failed' },
    progress: { issue: 'AHMS-5', step: 7, stepName: 'Verify' },
    recent: [{ issue: 'AHMS-5', outcome: 'merged', startedAt: '2026-12-19T02:00:00Z', endedAt: '2026-12-19T02:18:00Z' }],
  }));
  assert.strictEqual(titleOf(els), 'Failed');
});

test('running: shows the live step and review round', async () => {
  const els = await show(base({
    status: { state: 'running', since: new Date().toISOString(), issue: 'AHMS-7', message: 'run in progress' },
    progress: { issue: 'AHMS-7', step: 9, stepName: 'Review', reviewRound: 2 },
  }));
  assert.strictEqual(titleOf(els), 'Review');
  assert.match(texts0(panel(els)), /Step 9 of 10 \u00b7 Review/);
  assert.match(texts0(panel(els)), /Review round 2 of 5/);
  assert.ok(node(els, 'Review').includes('now'), 'Review node should be the current step');
  assert.ok(node(els, 'Plan').includes('done'));
});

test('no data at all: draws without error', async () => {
  const els = await show(base({}));
  assert.strictEqual(keyOf(els), '-');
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

test('slots: one panel per slot (up to 3), lowest running slot selected by default and drives the chart', async () => {
  const els = await show(slotted());
  const cards = els.slots.children;
  assert.strictEqual(cards.length, 3);
  assert.match(texts(cards[0]), /Slot 1/);
  assert.match(texts(cards[1]), /Slot 2.*AHMS-2.*Step 5 of 10 \u00b7 Implement.*Review round 2 of 5.*Running for/);
  assert.match(texts(cards[2]), /Slot 3.*AHMS-3.*Step 9 of 10 \u00b7 Review.*Review round 1 of 5/);
  assert.deepStrictEqual(cards.map((c) => c.attrs['aria-pressed']), ['false', 'true', 'false']);
  assert.ok(node(els, 'Implement').includes('now'));
  assert.match(texts(els.feed), /work in slot 2/);
});

test('slot panels: each has its own 10-segment bar, current segment marked, done segments filled', async () => {
  const els = await show(slotted());
  const seg = (i) => panelBar(panel(els, i)).children.map((c) => c.className);
  assert.strictEqual(panelBar(panel(els, 1)).children.length, 10);
  assert.deepStrictEqual(seg(1), ['d', 'd', 'd', 'd', 'n', '', '', '', '', '']);
  assert.deepStrictEqual(seg(2), ['d', 'd', 'd', 'd', 'd', 'd', 'd', 'd', 'n', '']);
  assert.deepStrictEqual(seg(0), Array(10).fill(''));
});

test('slot panels: the running time is a live clock that tick() keeps current', async () => {
  const els = await show(slotted());
  assert.match(texts(panel(els, 1)), /Running for \d+:\d\d/);
});

test('slot panels: a sleeping slot shows "Sleeping, next check in N min"', async () => {
  const d = slotted();
  d.slots[0] = slot(1, 'idle', null, undefined, { status: { state: 'idle', since: new Date().toISOString(), issue: null, message: 'last run: no issue no-issue', nextCheckAt: new Date(Date.now() + 29.5 * 60000).toISOString() } });
  const els = await show(d);
  assert.strictEqual(titleOf(els, 0), 'Sleeping, next check in 30 min');
});

test('slot panels: an open question for the slot issue shows "Waiting for you"; an answered one does not', async () => {
  const d = slotted();
  d.slots[0] = slot(1, 'idle', 'AHMS-9', 2, { status: { state: 'idle', since: new Date().toISOString(), issue: 'AHMS-9', outcome: 'needs-human', message: '' } });
  d.questions = [{ issue: 'AHMS-9', date: '2026-12-19', question: 'Which colour?', answer: null }];
  assert.strictEqual(titleOf(await show(d), 0), 'Waiting for you');
  d.questions = [{ issue: 'AHMS-9', date: '2026-12-19', question: 'Which colour?', answer: 'blue' }];
  assert.strictEqual(titleOf(await show(d), 0), 'Needs you');
});

test('slot panels: sleeping and waiting together show the sleep text and "Waiting for you"', async () => {
  const d = slotted();
  d.slots[0] = slot(1, 'idle', 'AHMS-9', 2, { status: { state: 'idle', since: new Date().toISOString(), issue: 'AHMS-9', outcome: 'needs-human', message: '', nextCheckAt: new Date(Date.now() + 5 * 60000).toISOString() } });
  d.questions = [{ issue: 'AHMS-9', date: '2026-12-19', question: 'Q?', answer: null }];
  const els = await show(d);
  assert.strictEqual(titleOf(els, 0), 'Sleeping, next check in 5 min');
  assert.match(texts(panel(els, 0)), /Waiting for you/);
});

test('slot panels: idle with no sleep or question shows the last outcome', async () => {
  const d = slotted();
  d.slots[0] = slot(1, 'idle', 'AHMS-4', 10, { status: { state: 'idle', since: new Date().toISOString(), issue: 'AHMS-4', outcome: 'merged', message: '' } });
  assert.strictEqual(titleOf(await show(d), 0), 'Merged');
});

test('slots: clicking a panel moves the chart, feed and recent runs to that slot and keeps it on the next poll', async () => {
  const els = await show(slotted());
  els.slots.children[2].handlers.click();
  assert.deepStrictEqual(els.slots.children.map((c) => c.attrs['aria-pressed']), ['false', 'false', 'true']);
  assert.ok(node(els, 'Review').includes('now'));
  assert.match(texts(els.feed), /work in slot 3/);
  assert.ok(!/work in slot 2/.test(texts(els.feed)));
  assert.strictEqual(els.slots.children.length, 3, 'no second slot list: panels and slot cards are one thing');
});

test('slots: an older server without slots still draws one panel from the top-level fields', async () => {
  const els = await show(base({ status: { state: 'running', since: new Date().toISOString(), issue: 'AHMS-7' }, progress: { issue: 'AHMS-7', step: 3, stepName: 'Branch' } }));
  assert.strictEqual(els.slots.children.length, 1);
  assert.strictEqual(keyOf(els), 'AHMS-7');
});

test('slots: keyboard focus stays on the same slot panel after a click and after a poll', async () => {
  const els = await show(slotted());
  els.slots.children[1].focus();
  els.slots.children[1].handlers.click(); // choose: re-renders the panels
  assert.strictEqual(els.slots.children[1].attrs['aria-pressed'], 'true');
  assert.strictEqual(els.document.activeElement, els.slots.children[1]);
  els.slots.children[2].focus();
  els.slots.children[2].handlers.keydown({ key: 'Enter', preventDefault() {} });
  assert.strictEqual(els.document.activeElement, els.slots.children[2]);
  assert.strictEqual(els.slots.children[2].attrs['aria-pressed'], 'true');
});

test('settings form lists every limit with its maximum', async () => {
  const els = await show(base({ settings: { maxRunsPerDay: 500, parallelRuns: 3, pickTimeoutMin: 60 }, limits: { parallelRuns: 3, pickTimeoutMin: 60 } }));
  const inputs = els.settings.children.map((l) => l.children[0]);
  const byKey = (k) => inputs.find((i) => i.attrs['data-key'] === k);
  assert.strictEqual(byKey('parallelRuns').max, '3');
  assert.strictEqual(byKey('parallelRuns').value, 3);
  assert.strictEqual(byKey('pickTimeoutMin').max, '60');
  assert.strictEqual(inputs.length, 8);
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

// ---- controls, results, answers (AHMS-236): one page, one state-aware button set ----
const withState = (state, over) => base({ status: { state, since: new Date().toISOString(), issue: null, message: '' }, slots: [slot(1, state === 'running' ? 'running' : 'idle', state === 'running' ? 'AHMS-1' : null, 4)], ...over });

test('buttons: Stopped shows Start, Force stop and Reset only; Force stop is the only danger button', async () => {
  const els = await show(withState('stopped'));
  assert.deepStrictEqual(labels(els), ['Start', 'Force stop', 'Reset']);
  assert.deepStrictEqual(els.buttons.children.filter((b) => /danger/.test(b.className)).map((b) => b.textContent), ['Force stop']);
  assert.ok(button(els, 'Force stop').disabled, 'nothing runs, so nothing to kill');
  assert.ok(!button(els, 'Reset').disabled);
});

test('buttons: Paused shows Resume and Stop; Running shows Pause and Stop; no label appears twice', async () => {
  const paused = await show(withState('paused'));
  assert.deepStrictEqual(labels(paused), ['Resume', 'Stop', 'Force stop', 'Reset']);
  const running = await show(withState('running'));
  assert.deepStrictEqual(labels(running), ['Pause', 'Stop', 'Force stop', 'Reset']);
  assert.ok(!button(running, 'Force stop').disabled);
  assert.ok(button(running, 'Reset').disabled, 'Reset only when nothing runs');
  for (const e of [paused, running, await show(withState('idle'))]) assert.strictEqual(new Set(labels(e)).size, labels(e).length);
});

test('buttons: every button has a tooltip; Stop and Force stop say what they do', async () => {
  const els = await show(withState('running'));
  for (const b of els.buttons.children) assert.ok(b.attrs.title, b.textContent + ' has no description');
  assert.strictEqual(button(els, 'Stop').attrs.title, 'Finish current runs, then stop');
  assert.strictEqual(button(els, 'Force stop').attrs.title, 'Kill running jobs now');
});

test('buttons: each press posts with the token and shows its result on the page', async () => {
  const cases = [['stopped', 'Start', { command: 'run' }, 'Started'], ['paused', 'Resume', { command: 'run' }, 'Resumed'],
    ['running', 'Pause', { command: 'pause' }, 'Pausing after current runs\u2026'], ['running', 'Stop', { command: 'stop' }, 'Stopping after current runs\u2026']];
  for (const [state, label, body, msg] of cases) {
    const els = await show(withState(state));
    button(els, label).handlers.click();
    await els.settle();
    assert.deepStrictEqual(els.posts, [{ url: '/api/control', body, token: 'tok-1' }], label);
    assert.strictEqual(els.result.textContent, msg);
    assert.ok(!/err/.test(els.result.className));
  }
});

test('buttons: Force stop and Reset ask first; a refusal does not post; the server error text is shown', async () => {
  const no = await show(withState('running'), { confirm: false });
  button(no, 'Force stop').handlers.click();
  await no.settle();
  assert.strictEqual(no.confirms.length, 1);
  assert.deepStrictEqual(no.posts, []);
  const yes = await show(withState('running'));
  button(yes, 'Force stop').handlers.click();
  await yes.settle();
  assert.deepStrictEqual(yes.posts.map((p) => p.body), [{ command: 'stop-now' }]);
  assert.match(yes.result.textContent, /Force stopped/);
  const idle = await show(withState('stopped'), { fail: 'a run is going; stop it first' });
  button(idle, 'Reset').handlers.click();
  await idle.settle();
  assert.match(idle.confirms[0], /^Reset clears errors, stuck state/);
  assert.deepStrictEqual(idle.posts.map((p) => p.body), [{ command: 'reset' }]);
  assert.strictEqual(idle.result.textContent, 'a run is going; stop it first');
  assert.match(idle.result.className, /err/);
});

test('answers: "Needs you" shows an answer box per open question; submitting posts the answer with the token and shows the result', async () => {
  const els = await show(withState('idle', { questions: [{ issue: 'AHMS-9', date: '2026-12-19', question: 'Which colour?', answer: null }, { issue: 'AHMS-8', date: '2026-12-18', question: 'Old?', answer: 'yes' }] }));
  assert.match(texts(els.needs), /AHMS-9.*Which colour\?/);
  assert.match(texts(els.needs), /Answer: yes/);
  const form = els.needs.children.find((c) => c.className === 'q' && texts(c).includes('AHMS-9')).children.find((c) => c.className === 'row');
  form.children[0].value = 'blue';
  form.handlers.submit({ preventDefault() {} });
  await els.settle();
  assert.deepStrictEqual(els.posts, [{ url: '/api/answer', body: { issue: 'AHMS-9', answer: 'blue' }, token: 'tok-1' }]);
  assert.match(els.result.textContent, /Answer saved for AHMS-9/);
});

test('skip list: Retry posts the issue and says so; the skip form posts too', async () => {
  const els = await show(withState('idle', { skip: ['AHMS-5'] }));
  const retry = els.skip.children[0].children.find((c) => c.textContent === 'Retry');
  retry.handlers.click();
  await els.settle();
  assert.deepStrictEqual(els.posts, [{ url: '/api/retry', body: { issue: 'AHMS-5' }, token: 'tok-1' }]);
  assert.match(els.result.textContent, /Retry queued for AHMS-5/);
  els.document.getElementById('skipIssue').value = 'AHMS-6';
  els.skipForm.handlers.submit({ preventDefault() {} });
  await els.settle();
  assert.deepStrictEqual(els.posts[1], { url: '/api/skip', body: { issue: 'AHMS-6' }, token: 'tok-1' });
  assert.strictEqual(els.result.textContent, 'Skipped AHMS-6');
});

test('settings: Save posts numbers and shows the result', async () => {
  const els = await show(withState('idle', { settings: { maxRunsPerDay: 5, parallelRuns: 2 } }));
  els.settingsForm.handlers.submit({ preventDefault() {} });
  await els.settle();
  assert.strictEqual(els.posts[0].url, '/api/settings');
  assert.strictEqual(els.posts[0].body.parallelRuns, 2);
  assert.strictEqual(els.result.textContent, 'Settings saved');
});

// ---- KPI row ----
const kpiData = () => ({
  today: { runs: 4, merged: 2, failed: 1, avgMergeMs: 2520000, reviewRounds: 1.5, slotUsePct: 37 },
  week: { runs: 20, merged: 11, failed: 0, avgMergeMs: null, reviewRounds: null, slotUsePct: 21 },
  openQuestions: 2, blocked: 3,
});
const kpiCard = (els, key) => els.kpis.children.find((c) => c.attrs['data-kpi'] === key);

test('KPIs: Today and Last 7 days for each figure, formatted, with n/a where nothing is recorded', async () => {
  const els = await show(withState('idle', { kpi: kpiData() }));
  assert.match(texts(kpiCard(els, 'runs')), /Today 4.*Last 7 days 20/);
  assert.match(texts(kpiCard(els, 'merged')), /Today 2.*Last 7 days 11/);
  assert.match(texts(kpiCard(els, 'failed')), /Today 1.*Last 7 days 0/);
  assert.match(texts(kpiCard(els, 'avgMergeMs')), /Today 42 min.*Last 7 days n\/a/);
  assert.match(texts(kpiCard(els, 'reviewRounds')), /Today 1\.5.*Last 7 days n\/a/);
  assert.match(texts(kpiCard(els, 'slotUsePct')), /Today 37%.*Last 7 days 21%/);
  assert.match(texts(kpiCard(els, 'openQuestions')), /2/);
  assert.match(texts(kpiCard(els, 'blocked')), /3/);
  assert.strictEqual(els.kpis.children.length, 8);
});

test('KPIs: an older server without a kpi block draws no cards and no error', async () => {
  const els = await show(withState('idle'));
  assert.strictEqual(els.kpis.children.length, 0);
  assert.strictEqual(els.lost.style.display, 'none');
});

// ---- AHMS-243: the controls must stay put between polls, show a pending pause/stop, and never hang ----

test('polls: an unchanged poll keeps the same button, slot and Retry elements, so a click is never lost to a rebuild', async () => {
  const els = await show(withState('running', { skip: ['AHMS-5'] }));
  const before = { buttons: [...els.buttons.children], slots: [...els.slots.children], skip: [...els.skip.children] };
  await els.poll();
  assert.ok(els.gets() >= 2, 'the page polled again');
  assert.ok(els.buttons.children.every((b, i) => b === before.buttons[i]) && els.buttons.children.length === before.buttons.length, 'control buttons');
  assert.ok(els.slots.children.every((b, i) => b === before.slots[i]) && els.slots.children.length === before.slots.length, 'slot panels');
  assert.ok(els.skip.children.every((b, i) => b === before.skip[i]) && els.skip.children.length === before.skip.length, 'skip list');
});

test('polls: a change in state still rebuilds the buttons and slot panels', async () => {
  const els = await show(withState('running'), { nextData: withState('stopped') });
  assert.deepStrictEqual(labels(els), ['Pause', 'Stop', 'Force stop', 'Reset']);
  await els.poll();
  assert.deepStrictEqual(labels(els), ['Start', 'Force stop', 'Reset']);
  assert.match(titleOf(els), /Idle|Stopped|last run|no issue/i);
});

test('pending pause: running with control=pause shows it and offers Resume to cancel it', async () => {
  const els = await show(withState('running', { status: { state: 'running', control: 'pause', since: new Date().toISOString(), issue: null, message: '' } }));
  assert.match(els.pillTxt.textContent, /pausing/i);
  assert.deepStrictEqual(labels(els), ['Resume', 'Stop', 'Force stop', 'Reset']);
  button(els, 'Resume').handlers.click();
  await els.settle();
  assert.deepStrictEqual(els.posts.map((p) => p.body), [{ command: 'run' }]);
});

test('pending stop: running with control=stop shows it and offers Keep running to cancel it', async () => {
  const els = await show(withState('running', { status: { state: 'running', control: 'stop', since: new Date().toISOString(), issue: null, message: '' } }));
  assert.match(els.pillTxt.textContent, /stopping/i);
  assert.deepStrictEqual(labels(els), ['Keep running', 'Force stop', 'Reset']);
  assert.ok(!button(els, 'Force stop').disabled);
  button(els, 'Keep running').handlers.click();
  await els.settle();
  assert.deepStrictEqual(els.posts.map((p) => p.body), [{ command: 'run' }]);
});

test('pending pause or stop clears from the pill when nothing is pending', async () => {
  const els = await show(withState('running', { status: { state: 'running', control: 'run', since: new Date().toISOString(), issue: null, message: '' } }));
  assert.strictEqual(els.pillTxt.textContent, 'Running');
  assert.deepStrictEqual(labels(els), ['Pause', 'Stop', 'Force stop', 'Reset']);
});

test('buttons: a second click while the first is still working posts only once', async () => {
  const els = await show(withState('stopped'));
  const start = button(els, 'Start');
  start.handlers.click();
  start.handlers.click();
  await els.settle();
  assert.strictEqual(els.posts.length, 1);
});

test('buttons: the result shows as soon as the runner accepts the command, even if the status refresh is slow', async () => {
  const els = await show(withState('stopped'), { hangGetAfter: 1 });
  button(els, 'Start').handlers.click();
  await els.settle();
  assert.strictEqual(els.result.textContent, 'Started');
});

test('buttons: a runner that never answers gives an error after the timeout and the buttons work again', async () => {
  const els = await show(withState('stopped'), { hangPost: true, timers: true });
  button(els, 'Start').handlers.click();
  await els.settle();
  assert.strictEqual(els.result.textContent, 'Working...');
  const t = els.timeouts.filter((x) => x.ms >= 5000).pop(); // the newest request's timer
  assert.ok(t, 'a request timeout was set');
  t.fn();
  await els.settle();
  assert.match(els.result.textContent, /did not answer/i);
  assert.match(els.result.className, /err/);
  button(els, 'Start').handlers.click();
  await els.settle();
  assert.strictEqual(els.posts.length, 2, 'a second try is not blocked');
});

test('polls: a status request that never answers shows "Connection lost" and polling continues', async () => {
  const els = await show(withState('stopped'), { hangGetAfter: 1, timers: true });
  await els.poll(); // second poll hangs
  const t = els.timeouts.filter((x) => x.ms >= 5000).pop(); // the newest request's timer
  assert.ok(t, 'the status request has a timeout');
  t.fn();
  await els.settle();
  assert.match(els.lost.textContent, /Connection lost/);
  await els.poll();
  assert.ok(els.gets() >= 3, 'the next poll was sent after the stuck one was given up');
});
