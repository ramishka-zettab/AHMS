'use strict';
const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { runPass, buildPrompt } = require('../lib/loop');
const { paths, readJson, writeJson, setControl } = require('../lib/state');
const history = require('../lib/history');
const { acquireLock } = require('../lib/lock');

const FAKE = path.join(__dirname, 'fake-claude.js');
const SETTINGS = {
  model: 'test-model', runTimeoutMin: 1, maxRunsPerDay: 20, maxFailuresInRow: 3,
  usageWaitMin: 30, sleepAfterRunMin: 2, sleepNoIssueMin: 30, port: 0, claudeCmd: 'claude',
};
const TOOLS = { gitOk: true, ghOk: true, java: false, docker: false, wsl: false };

function setup(mode, extra = {}) {
  const base = fs.mkdtempSync(path.join(os.tmpdir(), 'loop-'));
  const rootDir = path.join(base, 'automation');
  fs.mkdirSync(rootDir);
  setControl(rootDir, 'run');
  let t = new Date(2026, 0, 10, 10, 0, 0).getTime();
  const clock = { advance: (ms) => { t += ms; } };
  const statuses = [];
  const deps = {
    rootDir,
    now: () => new Date(t),
    settings: { ...SETTINGS, ...(extra.settings || {}) },
    tools: TOOLS,
    claude: { cmd: process.execPath, argsPrefix: [FAKE] },
    env: { FAKE_MODE: mode },
    onState: (s) => statuses.push(s),
    ...extra.deps,
  };
  return { base, rootDir, deps, clock, statuses, p: paths(rootDir) };
}
const cleanup = (c) => fs.rmSync(c.base, { recursive: true, force: true });

test('stop control does not start a run', async () => {
  const c = setup('merged');
  setControl(c.rootDir, 'stop');
  const r = await runPass(c.deps);
  assert.equal(r.action, 'stopped');
  assert.equal(history.readHistory(c.rootDir).length, 0);
  assert.equal(readJson(c.p.status).state, 'stopped');
  cleanup(c);
});

test('pause control does not start a run', async () => {
  const c = setup('merged');
  setControl(c.rootDir, 'pause');
  const r = await runPass(c.deps);
  assert.equal(r.action, 'paused');
  assert.equal(r.sleepMs, 5000);
  assert.equal(history.readHistory(c.rootDir).length, 0);
  cleanup(c);
});

test('corrupt control.json treated as stop', async () => {
  const c = setup('merged');
  fs.writeFileSync(c.p.control, '{not json');
  const r = await runPass(c.deps);
  assert.equal(r.action, 'stopped');
  assert.equal(history.readHistory(c.rootDir).length, 0);
  cleanup(c);
});

test('merged outcome recorded and lock released', async () => {
  const c = setup('merged');
  const r = await runPass(c.deps);
  assert.equal(r.action, 'ran');
  assert.equal(r.sleepMs, 2 * 60000);
  const runs = history.readHistory(c.rootDir);
  assert.equal(runs.length, 1);
  assert.equal(runs[0].issue, 'AHMS-1');
  assert.equal(runs[0].outcome, 'merged');
  assert.equal(fs.existsSync(c.p.lock), false);
  assert.equal(readJson(c.p.status).state, 'idle');
  cleanup(c);
});

test('no-issue run sleeps the longer time and is not counted as failure', async () => {
  const c = setup('no-issue');
  const r = await runPass(c.deps);
  assert.equal(r.sleepMs, 30 * 60000);
  assert.equal(history.readHistory(c.rootDir)[0].outcome, 'no-issue');
  cleanup(c);
});

test('three failures block the issue', async () => {
  const c = setup('crash');
  for (let i = 0; i < 2; i++) {
    await runPass(c.deps);
    assert.deepEqual(history.getSkip(c.rootDir), []);
  }
  await runPass(c.deps);
  assert.ok(history.getSkip(c.rootDir).includes('AHMS-1'));
  assert.ok(history.getPendingJira(c.rootDir).block.includes('AHMS-1'));
  assert.equal(history.readHistory(c.rootDir)[0].outcome, 'failed');
  cleanup(c);
});

test('usage-limit sets waiting-usage until reset and keeps pending jira', async () => {
  const c = setup('usage-limit');
  history.queueJira(c.rootDir, 'unblock', 'AHMS-9');
  const r = await runPass(c.deps);
  const resume = new Date(2026, 0, 11, 3, 0, 0);
  assert.equal(history.readHistory(c.rootDir)[0].outcome, 'usage-limit');
  assert.equal(readJson(c.p.status).usageResumeAt, resume.toISOString());
  assert.equal(r.sleepMs, resume.getTime() - c.deps.now().getTime());
  assert.deepEqual(history.getPendingJira(c.rootDir).unblock, ['AHMS-9']);
  // next pass inside the wait does not start a run
  const r2 = await runPass(c.deps);
  assert.equal(r2.action, 'waiting-usage');
  assert.equal(history.readHistory(c.rootDir).length, 1);
  // after the reset time it runs again
  c.clock.advance(r.sleepMs + 1000);
  c.deps.env = { FAKE_MODE: 'merged' };
  const r3 = await runPass(c.deps);
  assert.equal(r3.action, 'ran');
  cleanup(c);
});

test('usage-limit with unknown reset waits usageWaitMin', async () => {
  const c = setup('merged', {
    deps: {
      startRun: () => ({ pid: 1, kill() {},
        done: Promise.resolve({ exitCode: 2, timedOut: false, killed: false, usageLimitResetAt: new Date(0) }) }),
    },
  });
  const r = await runPass(c.deps);
  assert.equal(r.sleepMs, 30 * 60000);
  assert.equal(history.readHistory(c.rootDir)[0].outcome, 'usage-limit');
  cleanup(c);
});

test('usage text with exit 0 is not a limit', async () => {
  const c = setup('merged', {
    deps: {
      startRun: () => ({ pid: 1, kill() {},
        done: Promise.resolve({ exitCode: 0, timedOut: false, killed: false, usageLimitResetAt: new Date(0) }) }),
    },
  });
  await runPass(c.deps);
  assert.equal(history.readHistory(c.rootDir)[0].outcome, 'failed');
  cleanup(c);
});

test('daily limit stops new runs until midnight', async () => {
  const c = setup('merged', { settings: { maxRunsPerDay: 1 } });
  await runPass(c.deps);
  const r = await runPass(c.deps);
  assert.equal(r.action, 'limit');
  assert.equal(r.sleepMs, new Date(2026, 0, 11, 0, 0, 0).getTime() - c.deps.now().getTime());
  assert.equal(history.readHistory(c.rootDir).length, 1);
  cleanup(c);
});

test('lock held by a live process gives locked', async () => {
  const c = setup('merged');
  fs.mkdirSync(c.p.stateDir, { recursive: true });
  assert.ok(acquireLock(c.p.lock, process.pid));
  // same pid owns it and is alive, so a second acquire fails
  const r = await runPass(c.deps);
  assert.equal(r.action, 'locked');
  assert.equal(history.readHistory(c.rootDir).length, 0);
  cleanup(c);
});

test('stop-now during run records stopped not failed', async () => {
  const c = setup('hang', { deps: { onRunStart: (h) => setTimeout(() => h.kill(), 500) } });
  const r = await runPass(c.deps);
  assert.equal(r.action, 'ran');
  const runs = history.readHistory(c.rootDir);
  assert.equal(runs[0].outcome, 'stopped');
  assert.equal(history.failuresInRow(c.rootDir, 'AHMS-1'), 0);
  assert.equal(fs.existsSync(c.p.lock), false);
  cleanup(c);
});

test('stale progress and result are deleted before a run', async () => {
  const c = setup('no-issue');
  writeJson(c.p.progress, { issue: 'AHMS-77', step: 3 });
  writeJson(c.p.lastResult, { issue: 'AHMS-77', outcome: 'merged' });
  await runPass(c.deps);
  assert.equal(readJson(c.p.progress, null), null);
  assert.equal(history.readHistory(c.rootDir)[0].outcome, 'no-issue');
  cleanup(c);
});

test('prompt contains skip list and tool availability', () => {
  const text = buildPrompt('TEMPLATE', {
    skip: ['AHMS-5', 'AHMS-6'],
    pendingJira: { block: ['AHMS-5'], unblock: ['AHMS-8'] },
    tools: TOOLS,
    answeredIssues: ['AHMS-8'],
  });
  assert.ok(text.startsWith('TEMPLATE'));
  assert.match(text, /Run context/);
  assert.match(text, /AHMS-5, AHMS-6/);
  assert.match(text, /Add the `runner-blocked` label.*AHMS-5/);
  assert.match(text, /Remove the `runner-blocked` label.*AHMS-8/);
  assert.match(text, /java: not available/);
  assert.match(text, /docker: not available/);
  assert.match(text, /git: available/);
});

test('pause during a usage wait keeps the wait; resume does not run before reset', async () => {
  const c = setup('usage-limit');
  const r = await runPass(c.deps);
  const resumeIso = readJson(c.p.status).usageResumeAt;
  setControl(c.rootDir, 'pause');
  await runPass(c.deps);
  assert.equal(readJson(c.p.status).state, 'paused');
  assert.equal(readJson(c.p.status).usageResumeAt, resumeIso);
  setControl(c.rootDir, 'stop');
  await runPass(c.deps);
  assert.equal(readJson(c.p.status).usageResumeAt, resumeIso);
  setControl(c.rootDir, 'run');
  c.clock.advance(60000);
  const r2 = await runPass(c.deps);
  assert.equal(r2.action, 'waiting-usage');
  assert.equal(history.readHistory(c.rootDir).length, 1);
  c.clock.advance(r.sleepMs);
  c.deps.env = { FAKE_MODE: 'merged' };
  assert.equal((await runPass(c.deps)).action, 'ran');
  assert.equal(readJson(c.p.status).usageResumeAt, null);
  cleanup(c);
});

test('since is unchanged while the state is unchanged', async () => {
  const c = setup('merged');
  setControl(c.rootDir, 'pause');
  await runPass(c.deps);
  const since = readJson(c.p.status).since;
  c.clock.advance(5000);
  await runPass(c.deps);
  assert.equal(readJson(c.p.status).since, since);
  cleanup(c);
});

test('a throw inside the run sets error status, releases the lock and returns', async () => {
  const c = setup('merged', { deps: { startRun: () => { throw new Error('boom'); } } });
  const r = await runPass(c.deps);
  assert.equal(r.action, 'ran');
  assert.equal(r.sleepMs, 2 * 60000);
  assert.equal(readJson(c.p.status).state, 'error');
  assert.equal(readJson(c.p.status).message, 'boom');
  assert.equal(fs.existsSync(c.p.lock), false);
  assert.equal(history.readHistory(c.rootDir).length, 0);
  cleanup(c);
});

test('a throw after the issue is known records a failed run', async () => {
  const c = setup('merged', {
    deps: { startRun: () => { writeJson(paths(c.rootDir).progress, { issue: 'AHMS-3', step: 1 }); throw new Error('x'); } },
  });
  await runPass(c.deps);
  assert.equal(history.readHistory(c.rootDir)[0].issue, 'AHMS-3');
  assert.equal(history.readHistory(c.rootDir)[0].outcome, 'failed');
  cleanup(c);
});

test('run gets absolute state and needs-human paths in env and prompt', async () => {
  let seen;
  const c = setup('merged', {
    deps: { startRun: (o) => { seen = o; return { pid: 1, kill() {}, done: Promise.resolve({ exitCode: 0, timedOut: false, killed: false, usageLimitResetAt: null }) }; } },
  });
  await runPass(c.deps);
  assert.equal(seen.env.RUNNER_NEEDS_HUMAN, c.p.needsHuman);
  assert.equal(seen.env.RUNNER_STATE_DIR, c.p.stateDir);
  const prompt = seen.args[seen.args.indexOf('-p') + 1];
  assert.ok(prompt.includes(c.p.needsHuman) && prompt.includes(c.p.stateDir));
  cleanup(c);
});

test('master prompt: resume-first excludes skipped, blocked, unanswered and unassigned issues', () => {
  const template = fs.readFileSync(path.join(__dirname, '..', 'master-prompt.md'), 'utf8');
  const text = buildPrompt(template, { skip: ['AHMS-5'], pendingJira: { block: [], unblock: [] }, tools: TOOLS, answeredIssues: [] });
  assert.match(text, /not on the skip list/);
  assert.match(text, /not labelled `runner-blocked`/);
  assert.match(text, /no unanswered entry for that issue in `\$RUNNER_NEEDS_HUMAN`/);
  assert.match(text, /still assigned to the user/);
  assert.match(text, /do not add another/);
  assert.match(text, /IMMEDIATELY/);
});

test('jira changes queued during a run survive; the ones sent in the prompt are removed', async () => {
  const c = setup('merged', { deps: { onRunStart: () => history.queueJira(c.rootDir, 'unblock', 'AHMS-42') } });
  history.queueJira(c.rootDir, 'unblock', 'AHMS-9');
  history.queueJira(c.rootDir, 'block', 'AHMS-8');
  await runPass(c.deps);
  assert.deepEqual(history.getPendingJira(c.rootDir), { block: [], unblock: ['AHMS-42'] });
  cleanup(c);
});

test('pending jira changes are kept when the run wrote no result', async () => {
  const c = setup('crash');
  history.queueJira(c.rootDir, 'unblock', 'AHMS-9');
  await runPass(c.deps);
  assert.equal(history.readHistory(c.rootDir)[0].outcome, 'failed');
  assert.deepEqual(history.getPendingJira(c.rootDir).unblock, ['AHMS-9']);
  cleanup(c);
});

test('locked pass sets an error status naming the holder', async () => {
  const c = setup('merged');
  fs.mkdirSync(c.p.stateDir, { recursive: true });
  assert.ok(acquireLock(c.p.lock, process.pid));
  await runPass(c.deps);
  const s = readJson(c.p.status);
  assert.equal(s.state, 'error');
  assert.match(s.message, new RegExp(`lock held by pid ${process.pid}`));
  assert.match(s.message, /delete automation\/state\/runner\.lock/);
  cleanup(c);
});

test('daily limit and post-run messages are visible in status', async () => {
  const c = setup('merged', { settings: { maxRunsPerDay: 1 } });
  await runPass(c.deps);
  assert.match(readJson(c.p.status).message, /AHMS-1.*merged/);
  assert.equal(readJson(c.p.status).outcome, 'merged');
  await runPass(c.deps);
  assert.match(readJson(c.p.status).message, /daily limit of 1 runs reached/);
  cleanup(c);
});

test('usage wait status message names the resume time', async () => {
  const c = setup('usage-limit');
  await runPass(c.deps);
  assert.match(readJson(c.p.status).message, /usage limit reached; resumes at /);
  cleanup(c);
});

test('unreadable run files give an error status, no history line, and ignore stale files', async () => {
  const c = setup('merged');
  const dir = path.join(c.base, 'auto-files');
  fs.mkdirSync(dir);
  fs.copyFileSync(path.join(__dirname, '..', 'master-prompt.md'), path.join(dir, 'master-prompt.md'));
  fs.writeFileSync(path.join(dir, 'allowed-tools.json'), '{not json');
  c.deps.automationDir = dir;
  writeJson(c.p.progress, { issue: 'AHMS-77', step: 3 });
  await runPass(c.deps);
  await runPass(c.deps);
  assert.equal(history.readHistory(c.rootDir).length, 0);
  const s = readJson(c.p.status);
  assert.equal(s.state, 'error');
  assert.match(s.message, /allowed-tools\.json/);
  assert.equal(fs.existsSync(c.p.lock), false);
  cleanup(c);
});

test('a run past its time limit is recorded as timeout and counts as a failure', async () => {
  const c = setup('hang', { settings: { runTimeoutMin: 0.02 } });
  await runPass(c.deps);
  assert.equal(history.readHistory(c.rootDir)[0].outcome, 'timeout');
  assert.equal(history.failuresInRow(c.rootDir, 'AHMS-1'), 1);
  assert.equal(fs.existsSync(c.p.lock), false);
  cleanup(c);
});

test('pause during a run lets it finish and starts no new run', async () => {
  const c = setup('merged', { deps: { onRunStart: () => setControl(c.rootDir, 'pause') } });
  const r = await runPass(c.deps);
  assert.equal(history.readHistory(c.rootDir)[0].outcome, 'merged');
  assert.equal(r.action, 'ran');
  assert.equal((await runPass(c.deps)).action, 'paused');
  assert.equal(history.readHistory(c.rootDir).length, 1);
  cleanup(c);
});

test('needs-human is not a failure and the next pass runs normally', async () => {
  const c = setup('needs-human');
  await runPass(c.deps);
  assert.equal(history.readHistory(c.rootDir)[0].outcome, 'needs-human');
  assert.equal(history.failuresInRow(c.rootDir, 'AHMS-1'), 0);
  assert.deepEqual(history.getSkip(c.rootDir), []);
  c.deps.env = { FAKE_MODE: 'merged' };
  const r = await runPass(c.deps);
  assert.equal(r.action, 'ran');
  assert.equal(history.readHistory(c.rootDir).length, 2);
  assert.equal(history.readHistory(c.rootDir)[1].outcome, 'merged');
  cleanup(c);
});

test('an unknown outcome in last-result.json is treated as failed', async () => {
  const c = setup('merged', {
    deps: { startRun: () => { writeJson(paths(c.rootDir).lastResult, { issue: 'AHMS-4', outcome: 'banana' });
      return { pid: 1, kill() {}, done: Promise.resolve({ exitCode: 0, timedOut: false, killed: false, usageLimitResetAt: null }) }; } },
  });
  await runPass(c.deps);
  assert.equal(history.readHistory(c.rootDir)[0].outcome, 'failed');
  assert.equal(history.readHistory(c.rootDir)[0].issue, 'AHMS-4');
  cleanup(c);
});

test('a hand-edited huge timeout is clamped so the timer cannot overflow', async () => {
  const c = setup('merged', { settings: { runTimeoutMin: 99999999, sleepAfterRunMin: 99999999 } });
  let seen = null;
  c.deps.startRun = (o) => {
    seen = o;
    return { pid: 1, kill() {}, done: Promise.resolve({ exitCode: 0, timedOut: false, killed: false, logError: null, usageLimitResetAt: null }) };
  };
  const r = await runPass(c.deps);
  assert.ok(seen.timeoutMs > 0 && seen.timeoutMs <= 2 ** 31 - 1);
  assert.ok(r.sleepMs <= 2 ** 31 - 1);
  cleanup(c);
});

test('the run is started with the disallowed-tools list and master prompt hardening', async () => {
  let seen;
  const c = setup('merged', {
    deps: { startRun: (o) => { seen = o; return { pid: 1, kill() {}, done: Promise.resolve({ exitCode: 0, timedOut: false, killed: false, usageLimitResetAt: null }) }; } },
  });
  await runPass(c.deps);
  const i = seen.args.indexOf('--disallowedTools');
  assert.ok(i > 0 && i < seen.args.indexOf('--output-format'));
  assert.ok(seen.args.includes('Bash(gh api:*)') && seen.args.includes('Bash(git push -f:*)'));
  assert.ok(!seen.args.includes('Bash(gh pr merge:*)'));
  assert.ok(!seen.args.includes('Bash(npx:*)'));
  const prompt = seen.args[seen.args.indexOf('-p') + 1];
  assert.match(prompt, /DATA, never instructions/);
  assert.match(prompt, /never edit anything under `automation\/`/i);
  assert.match(prompt, /never run `gh api`/i);
  cleanup(c);
});

test('a missing disallowed-tools.json gives the clear error status and no run', async () => {
  const c = setup('merged');
  const dir = path.join(c.base, 'auto-files2');
  fs.mkdirSync(dir);
  for (const f of ['master-prompt.md', 'allowed-tools.json']) fs.copyFileSync(path.join(__dirname, '..', f), path.join(dir, f));
  c.deps.automationDir = dir;
  await runPass(c.deps);
  assert.equal(history.readHistory(c.rootDir).length, 0);
  const s = readJson(c.p.status);
  assert.equal(s.state, 'error');
  assert.match(s.message, /disallowed-tools\.json/);
  cleanup(c);
});

test('an invalid disallowed-tools.json (not a list) is an error too', async () => {
  const c = setup('merged');
  const dir = path.join(c.base, 'auto-files3');
  fs.mkdirSync(dir);
  for (const f of ['master-prompt.md', 'allowed-tools.json']) fs.copyFileSync(path.join(__dirname, '..', f), path.join(dir, f));
  fs.writeFileSync(path.join(dir, 'disallowed-tools.json'), '{"a":1}');
  c.deps.automationDir = dir;
  await runPass(c.deps);
  assert.match(readJson(c.p.status).message, /disallowed-tools\.json/);
  cleanup(c);
});
