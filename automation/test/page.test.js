'use strict';
const test = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');

const page = fs.readFileSync(path.join(__dirname, '..', 'public', 'index.html'), 'utf8');

test('dashboard page never uses innerHTML', () => {
  assert.ok(!/innerHTML|outerHTML|insertAdjacentHTML|document\.write/.test(page));
});

test('dashboard page references no external URLs', () => {
  assert.ok(!/https?:\/\//.test(page));
  assert.ok(!/<(link|img|iframe)\b/i.test(page));
  assert.ok(!/<script[^>]*\ssrc=/i.test(page));
});

test('dashboard page resets polling after render errors and shows last run when not running', () => {
  assert.match(page, /\.finally\(function \(\) \{ inFlight = null; \}\)/);
  assert.match(page, /try \{ render\(d\); \} catch/);
  assert.match(page, /Last run: /);
  assert.match(page, /if \(s\.message\) d\.push/);
});

test('dashboard page shows the 10-step pipeline, recent runs and the activity feed', () => {
  assert.match(page, /id="pipe"/);
  assert.match(page, /'Understand', 'Clarify', 'Branch', 'Plan', 'Implement', 'Debug', 'Verify', 'Document', 'Review', 'Finish'/);
  assert.match(page, /function renderFeed/);
  assert.match(page, /renderFeed\(v\.activity\)/); // v = the selected slot's view of the status
  assert.match(page, /<details><summary>Raw log/);
});

test('dashboard settings inputs get their max from the status limits', () => {
  assert.match(page, /inp\.max = String\(limits\[k\]\)/);
});

test('dashboard settings form covers parallelRuns and pickTimeoutMin', () => {
  assert.match(page, /SETTING_KEYS = \[[^\]]*'parallelRuns'[^\]]*\]/);
  assert.match(page, /SETTING_KEYS = \[[^\]]*'pickTimeoutMin'[^\]]*\]/);
});

test('dashboard Reset button confirms, posts reset and is disabled while a run is going', () => {
  assert.match(page, /Reset clears errors, stuck state, leftover progress and failure counts\. It keeps branches, PRs, owned work, history, the skip list and your answers\. The runner will be Stopped; press Start afterwards\. Continue\?/);
  assert.match(page, /command: 'reset'/);
  assert.match(page, /\.disabled = s\.state === 'running'/);
});

// ---- run the page script against a stub DOM ----
const vm = require('node:vm');
const script = /<script>([\s\S]*)<\/script>/.exec(page)[1];

function makeEl(tag) {
  return {
    tag, children: [], style: {}, className: '', textContent: '', attrs: {}, handlers: {}, disabled: false,
    scrollTop: 0, clientHeight: 0, scrollHeight: 0,
    appendChild(c) { this.children.push(c); c.parentNode = this; return c; },
    replaceChildren(...c) { this.children = c; },
    setAttribute(k, v) { this.attrs[k] = v; },
    getAttribute(k) { return this.attrs[k] === undefined ? null : this.attrs[k]; },
    removeAttribute(k) { delete this.attrs[k]; },
    addEventListener(t, fn) { this.handlers[t] = fn; },
  };
}
const texts = (e) => [e.textContent, ...e.children.map(texts)].filter(Boolean).join(' ');

async function run(data) {
  const els = {};
  const posts = [];
  const confirms = [];
  const document = {
    activeElement: null,
    getElementById: (id) => { if (!els[id]) { els[id] = makeEl('div'); els[id].parentNode = makeEl('div'); } return els[id]; },
    createElement: makeEl,
    createTextNode: (t) => ({ textContent: String(t) }),
    querySelector: () => null,
  };
  const fetch = (url, opts) => {
    if (opts && opts.method === 'POST') {
      posts.push({ url, body: JSON.parse(opts.body) });
      return Promise.resolve({ ok: false, status: 409, json: () => Promise.resolve({ error: 'a run is going; stop it first' }) });
    }
    return Promise.resolve({ ok: true, json: () => Promise.resolve(data) });
  };
  const confirm = (m) => { confirms.push(m); return true; };
  vm.runInNewContext(script, { document, fetch, setInterval() {}, confirm, Date, Number, String, JSON, Math, isNaN });
  const settle = async () => { for (let i = 0; i < 8; i++) await new Promise((r) => setImmediate(r)); };
  await settle();
  return { els, posts, confirms, settle };
}

const slot = (n, state, issue, step, over) => ({
  slot: n,
  status: { state, since: new Date().toISOString(), issue: issue || null, pid: null, message: '' },
  progress: issue ? { issue, step, stepName: 'Plan', reviewRound: null } : null,
  activity: [{ kind: 'say', text: 'work in slot ' + n }],
  logTail: 'log ' + n,
  ...over,
});
const status = (over) => ({
  status: { state: 'running', since: new Date().toISOString(), issue: 'AHMS-1', message: '' },
  progress: { issue: 'AHMS-1', step: 4, stepName: 'Plan' },
  settings: { maxRunsPerDay: 500, parallelRuns: 3, pickTimeoutMin: 60 },
  limits: { parallelRuns: 3, pickTimeoutMin: 60 },
  today: { runs: 1, merged: 0, blocked: 0 },
  activity: [], questions: [], skip: [], recent: [], logTail: '',
  slots: [slot(1, 'idle', null), slot(2, 'running', 'AHMS-2', 5, { progress: { issue: 'AHMS-2', step: 5, stepName: 'Implement', reviewRound: 2 } }), slot(3, 'running', 'AHMS-3', 4)],
  ...over,
});

test('dashboard renders one card per slot and defaults to the lowest running slot', async () => {
  const { els } = await run(status());
  const cards = els.slots.children;
  assert.strictEqual(cards.length, 3);
  assert.ok(cards.every((c) => c.tag === 'button'));
  assert.match(texts(cards[0]), /Slot 1.*idle/);
  assert.match(texts(cards[1]), /Slot 2.*running.*AHMS-2.*step 5\/10 \(Implement\).*review round 2/);
  assert.deepStrictEqual(cards.map((c) => c.attrs['aria-pressed']), ['false', 'true', 'false']);
  assert.match(texts(els.now), /AHMS-2/);
  assert.match(texts(els.feed), /work in slot 2/);
  assert.strictEqual(els.log.textContent, 'log 2');
});

test('clicking a slot card selects it for the Now panel, feed and log, and it persists across polls', async () => {
  const { els, settle } = await run(status());
  els.slots.children[2].handlers.click();
  await settle();
  assert.deepStrictEqual(els.slots.children.map((c) => c.attrs['aria-pressed']), ['false', 'false', 'true']);
  assert.match(texts(els.now), /AHMS-3/);
  assert.match(texts(els.feed), /work in slot 3/);
  assert.strictEqual(els.log.textContent, 'log 3');
});

test('dashboard falls back to the top-level fields when the server sends no slots', async () => {
  const d = status(); delete d.slots; d.logTail = 'top log';
  const { els } = await run(d);
  assert.strictEqual(els.slots.children.length, 0);
  assert.match(texts(els.now), /AHMS-1/);
  assert.strictEqual(els.log.textContent, 'top log');
});

test('Reset: disabled while running; when allowed it confirms, posts reset and shows a 409 error', async () => {
  const running = await run(status());
  const reset = (r) => r.els.buttons.children.find((b) => b.textContent === 'Reset');
  assert.ok(reset(running).disabled, 'Reset must be disabled while running');
  assert.ok(/danger/.test(reset(running).className));
  const idle = await run(status({ status: { state: 'stopped', since: new Date().toISOString(), issue: null, message: '' }, slots: [slot(1, 'stopped', null)] }));
  const b = reset(idle);
  assert.ok(!b.disabled);
  b.handlers.click();
  await idle.settle();
  assert.strictEqual(idle.confirms.length, 1);
  assert.match(idle.confirms[0], /^Reset clears errors, stuck state/);
  assert.deepStrictEqual(idle.posts, [{ url: '/api/control', body: { command: 'reset' } }]);
  assert.strictEqual(idle.els.msg.textContent, 'a run is going; stop it first');
});

test('dashboard settings form shows parallelRuns and pickTimeoutMin with their limits', async () => {
  const { els } = await run(status());
  const inputs = els.settings.children.map((l) => l.children[0]);
  const byKey = (k) => inputs.find((i) => i.attrs['data-key'] === k);
  assert.strictEqual(byKey('parallelRuns').max, '3');
  assert.strictEqual(byKey('parallelRuns').value, 3);
  assert.strictEqual(byKey('pickTimeoutMin').max, '60');
});

test('waiting-usage keeps the resume time beside a slot error message', async () => {
  const { els } = await run(status({ status: { state: 'waiting-usage', since: new Date().toISOString(), issue: null, message: 'slot 2: boom', usageResumeAt: '2026-12-20T10:00:00.000Z' } }));
  assert.match(els.detail.textContent, /resumes .* \| slot 2: boom/);
});
