'use strict';
const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { runPass, buildPrompt } = require('../lib/loop');
const { paths, slotPaths, readJson, writeJson, setControl } = require('../lib/state');
const { createCoordinator } = require('../lib/slots');
const history = require('../lib/history');

const FAKE = path.join(__dirname, 'fake-claude.js');
const SETTINGS = {
  model: 'test-model', runTimeoutMin: 1, maxRunsPerDay: 20, maxFailuresInRow: 3,
  usageWaitMin: 30, pickTimeoutMin: 10, sleepAfterRunMin: 2, sleepNoIssueMin: 30, port: 0, claudeCmd: 'claude',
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
    slot: 1,
    now: () => new Date(t),
    settings: { ...SETTINGS, ...(extra.settings || {}) },
    tools: TOOLS,
    claude: { cmd: process.execPath, argsPrefix: [FAKE] },
    env: { FAKE_MODE: mode },
    onState: (s) => statuses.push(s),
    ...extra.deps,
  };
  return { base, rootDir, deps, clock, statuses, p: paths(rootDir), s1: slotPaths(rootDir, 1) };
}
const cleanup = (c) => fs.rmSync(c.base, { recursive: true, force: true });

test('stop control does not start a run', async () => {
  const c = setup('merged');
  setControl(c.rootDir, 'stop');
  const r = await runPass(c.deps);
  assert.equal(r.action, 'stopped');
  assert.equal(history.readHistory(c.rootDir).length, 0);
  assert.equal(readJson(c.s1.status).state, 'stopped');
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
  assert.equal(readJson(c.s1.status).state, 'idle');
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
  assert.equal(readJson(c.s1.status).usageResumeAt, resume.toISOString());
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

test('a detected usage limit is usage-limit even with exit 0, and is not a counted failure (AHMS-237)', async () => {
  const c = setup('merged', {
    deps: {
      startRun: () => ({ pid: 1, kill() {},
        done: Promise.resolve({ exitCode: 0, timedOut: false, killed: false, usageLimitResetAt: new Date(0), usageLimitStrict: true }) }),
    },
  });
  const r = await runPass(c.deps);
  assert.equal(history.readHistory(c.rootDir)[0].outcome, 'usage-limit');
  assert.equal(r.sleepMs, 30 * 60000);
  cleanup(c);
});

test('legacy "rate limit" wording with exit 0 stays failed (AHMS-237)', async () => {
  const c = setup('merged', {
    deps: {
      startRun: () => ({ pid: 1, kill() {},
        done: Promise.resolve({ exitCode: 0, timedOut: false, killed: false, usageLimitResetAt: new Date(0), usageLimitStrict: false }) }),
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

test('runPass does not create or remove runner.lock', async () => {
  const c = setup('merged');
  fs.mkdirSync(c.p.stateDir, { recursive: true });
  fs.writeFileSync(c.p.lock, '424242');
  const r = await runPass(c.deps);
  assert.equal(r.action, 'ran');
  assert.equal(fs.readFileSync(c.p.lock, 'utf8'), '424242');
  assert.equal(history.readHistory(c.rootDir).length, 1);
  fs.rmSync(c.p.lock);
  await runPass(c.deps);
  assert.equal(fs.existsSync(c.p.lock), false);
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
  writeJson(c.s1.progress, { issue: 'AHMS-77', step: 3 });
  writeJson(c.s1.lastResult, { issue: 'AHMS-77', outcome: 'merged' });
  await runPass(c.deps);
  assert.equal(readJson(c.s1.progress, null), null);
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
  const resumeIso = readJson(c.s1.status).usageResumeAt;
  setControl(c.rootDir, 'pause');
  await runPass(c.deps);
  assert.equal(readJson(c.s1.status).state, 'paused');
  assert.equal(readJson(c.s1.status).usageResumeAt, resumeIso);
  setControl(c.rootDir, 'stop');
  await runPass(c.deps);
  assert.equal(readJson(c.s1.status).usageResumeAt, resumeIso);
  setControl(c.rootDir, 'run');
  c.clock.advance(60000);
  const r2 = await runPass(c.deps);
  assert.equal(r2.action, 'waiting-usage');
  assert.equal(history.readHistory(c.rootDir).length, 1);
  c.clock.advance(r.sleepMs);
  c.deps.env = { FAKE_MODE: 'merged' };
  assert.equal((await runPass(c.deps)).action, 'ran');
  assert.equal(readJson(c.s1.status).usageResumeAt, null);
  cleanup(c);
});

test('since is unchanged while the state is unchanged', async () => {
  const c = setup('merged');
  setControl(c.rootDir, 'pause');
  await runPass(c.deps);
  const since = readJson(c.s1.status).since;
  c.clock.advance(5000);
  await runPass(c.deps);
  assert.equal(readJson(c.s1.status).since, since);
  cleanup(c);
});

test('a throw inside the run sets error status, releases the lock and returns', async () => {
  const c = setup('merged', { deps: { startRun: () => { throw new Error('boom'); } } });
  const r = await runPass(c.deps);
  assert.equal(r.action, 'ran');
  assert.equal(r.sleepMs, 2 * 60000);
  assert.equal(readJson(c.s1.status).state, 'error');
  assert.equal(readJson(c.s1.status).message, 'boom');
  assert.equal(fs.existsSync(c.p.lock), false);
  assert.equal(history.readHistory(c.rootDir).length, 0);
  cleanup(c);
});

test('a throw after the issue is known records a failed run', async () => {
  const c = setup('merged', {
    deps: { startRun: () => { writeJson(c.s1.progress, { issue: 'AHMS-3', step: 1 }); throw new Error('x'); } },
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

test('daily limit and post-run messages are visible in status', async () => {
  const c = setup('merged', { settings: { maxRunsPerDay: 1 } });
  await runPass(c.deps);
  assert.match(readJson(c.s1.status).message, /AHMS-1.*merged/);
  assert.equal(readJson(c.s1.status).outcome, 'merged');
  await runPass(c.deps);
  assert.match(readJson(c.s1.status).message, /daily limit of 1 runs reached/);
  cleanup(c);
});

test('usage wait status message names the resume time', async () => {
  const c = setup('usage-limit');
  await runPass(c.deps);
  assert.match(readJson(c.s1.status).message, /usage limit reached; resumes at /);
  cleanup(c);
});

test('unreadable run files give an error status, no history line, and ignore stale files', async () => {
  const c = setup('merged');
  const dir = path.join(c.base, 'auto-files');
  fs.mkdirSync(dir);
  fs.copyFileSync(path.join(__dirname, '..', 'master-prompt.md'), path.join(dir, 'master-prompt.md'));
  fs.writeFileSync(path.join(dir, 'allowed-tools.json'), '{not json');
  c.deps.automationDir = dir;
  writeJson(c.s1.progress, { issue: 'AHMS-77', step: 3 });
  await runPass(c.deps);
  await runPass(c.deps);
  assert.equal(history.readHistory(c.rootDir).length, 0);
  const s = readJson(c.s1.status);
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
    deps: { startRun: () => { writeJson(c.s1.lastResult, { issue: 'AHMS-4', outcome: 'banana' });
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

test('every run gets the artifact read-only guard as a PreToolUse hook (AHMS-231)', async () => {
  let seen;
  const c = setup('merged', {
    deps: { startRun: (o) => { seen = o; return { pid: 1, kill() {}, done: Promise.resolve({ exitCode: 0, timedOut: false, killed: false, usageLimitResetAt: null }) }; } },
  });
  await runPass(c.deps);
  const i = seen.args.indexOf('--settings');
  assert.ok(i > 0 && i < seen.args.indexOf('--output-format'));
  const entry = JSON.parse(seen.args[i + 1]).hooks.PreToolUse[0];
  assert.match(entry.matcher, /\bArtifact\b/);
  const guard = require('node:path').join(__dirname, '..', 'artifact-guard.js');
  assert.ok(entry.hooks[0].command.includes(`"${guard}"`), entry.hooks[0].command);
  assert.ok(require('node:fs').existsSync(guard));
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
  const s = readJson(c.s1.status);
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
  assert.match(readJson(c.s1.status).message, /disallowed-tools\.json/);
  cleanup(c);
});

const okRun = (seen) => (o) => { if (seen) seen.push(o); return { pid: 1, kill() {}, done: Promise.resolve({ exitCode: 0, timedOut: false, killed: false, usageLimitResetAt: null }) }; };

test('slot 2 uses only its own slot folder, tags history and log with the slot', async () => {
  const c = setup('merged', { deps: { slot: 2 } });
  const s2 = slotPaths(c.rootDir, 2);
  await runPass(c.deps);
  assert.equal(readJson(s2.lastResult).outcome, 'merged');
  assert.equal(readJson(s2.status).state, 'idle');
  assert.equal(fs.existsSync(c.s1.status), false);
  assert.equal(fs.existsSync(c.s1.lastResult), false);
  const run = history.readHistory(c.rootDir)[0];
  assert.equal(run.slot, 2);
  assert.ok(run.log.endsWith('-s2.log'));
  cleanup(c);
});

test('slot 2 waits while slot 1 is picking and starts no process', async () => {
  const coord = createCoordinator({ rootDir: '', now: () => new Date() });
  const seen = [];
  const c = setup('merged', { deps: { slot: 2, startRun: okRun(seen) } });
  coord.tryBeginPick(1, 600000);
  c.deps.coord = coord;
  const r = await runPass(c.deps);
  assert.deepEqual(r, { action: 'waiting-pick', sleepMs: 5000 });
  assert.equal(seen.length, 0);
  const s = readJson(slotPaths(c.rootDir, 2).status);
  assert.equal(s.state, 'idle');
  assert.match(s.message, /waiting for another slot to pick/);
  assert.equal(history.readHistory(c.rootDir).length, 0);
  cleanup(c);
});

test('every run gets CLAUDE_CODE_ENTRYPOINT=claude-desktop so the Artifact tool is offered', async () => {
  const seen = [];
  const c = setup('merged', { deps: { startRun: okRun(seen) } });
  const before = process.env.CLAUDE_CODE_ENTRYPOINT;
  process.env.CLAUDE_CODE_ENTRYPOINT = 'cli'; // an inherited value must be overridden
  try {
    await runPass(c.deps);
  } finally {
    if (before === undefined) delete process.env.CLAUDE_CODE_ENTRYPOINT; else process.env.CLAUDE_CODE_ENTRYPOINT = before;
  }
  assert.equal(seen[0].env.CLAUDE_CODE_ENTRYPOINT, 'claude-desktop');
  cleanup(c);
});

test('slot 2 prompt lists slot 1 issue as taken and env has RUNNER_SLOT_DIR', async () => {
  const seen = [];
  const c = setup('merged', { deps: { slot: 2, startRun: okRun(seen) } });
  const coord = createCoordinator({ rootDir: c.rootDir, now: c.deps.now });
  writeJson(c.s1.progress, { issue: 'AHMS-5', step: 2 });
  coord.setRunning(1, true);
  c.deps.coord = coord;
  await runPass(c.deps);
  assert.equal(seen[0].env.RUNNER_SLOT_DIR, slotPaths(c.rootDir, 2).dir);
  const prompt = seen[0].args[seen[0].args.indexOf('-p') + 1];
  assert.match(prompt, /Issues taken by other slots \(do not pick or resume these\): AHMS-5/);
  assert.ok(prompt.includes(slotPaths(c.rootDir, 2).dir));
  cleanup(c);
});

test('the slot holding pending jira gets the lists; another slot gets none and does not remove them', async () => {
  const seen = [];
  const c = setup('merged', { deps: { slot: 2, startRun: okRun(seen) } });
  const coord = createCoordinator({ rootDir: c.rootDir, now: c.deps.now });
  history.queueJira(c.rootDir, 'unblock', 'AHMS-9');
  history.queueJira(c.rootDir, 'block', 'AHMS-8');
  assert.ok(coord.claimPendingJira(1));
  c.deps.coord = coord;
  writeJson(slotPaths(c.rootDir, 2).lastResult, { issue: 'AHMS-3', outcome: 'merged' });
  c.deps.startRun = (o) => { writeJson(slotPaths(c.rootDir, 2).lastResult, { issue: 'AHMS-3', outcome: 'merged' }); return okRun(seen)(o); };
  await runPass(c.deps);
  const prompt = seen[0].args[seen[0].args.indexOf('-p') + 1];
  assert.match(prompt, /Add the `runner-blocked` label.*: none/);
  assert.match(prompt, /Remove the `runner-blocked` label from: none/);
  assert.deepEqual(history.getPendingJira(c.rootDir), { block: ['AHMS-8'], unblock: ['AHMS-9'] });
  cleanup(c);
});

test('a usage limit in slot 1 makes a slot 2 pass wait and start nothing', async () => {
  const c = setup('usage-limit');
  await runPass(c.deps);
  assert.ok(readJson(c.p.usageWait).resumeAt);
  const seen = [];
  const c2 = { ...c.deps, slot: 2, startRun: okRun(seen) };
  const r = await runPass(c2);
  assert.equal(r.action, 'waiting-usage');
  assert.equal(seen.length, 0);
  cleanup(c);
});

test('a past usage-wait.json is ignored', async () => {
  const c = setup('merged');
  writeJson(c.p.usageWait, { resumeAt: new Date(2026, 0, 10, 9, 0, 0).toISOString() });
  assert.equal((await runPass(c.deps)).action, 'ran');
  cleanup(c);
});

test('waiting-pick keeps the last run info in the slot status', async () => {
  const coord = createCoordinator({ rootDir: '', now: () => new Date() });
  const c = setup('merged', { deps: { slot: 2, startRun: okRun([]) } });
  writeJson(slotPaths(c.rootDir, 2).status, { state: 'idle', issue: 'AHMS-9', outcome: 'merged' });
  coord.tryBeginPick(1, 600000);
  c.deps.coord = coord;
  await runPass(c.deps);
  const s = readJson(slotPaths(c.rootDir, 2).status);
  assert.equal(s.issue, 'AHMS-9');
  assert.equal(s.outcome, 'merged');
  cleanup(c);
});

test('daily limit counts runs in flight in other slots', async () => {
  const seen = [];
  const c = setup('merged', { settings: { maxRunsPerDay: 1 }, deps: { slot: 2, startRun: okRun(seen) } });
  const coord = createCoordinator({ rootDir: c.rootDir, now: c.deps.now });
  coord.setRunning(1, true);
  c.deps.coord = coord;
  const r = await runPass(c.deps);
  assert.equal(r.action, 'waiting-limit');
  assert.equal(r.sleepMs, 5000);
  assert.match(readJson(slotPaths(c.rootDir, 2).status).message, /daily limit reached by runs in progress; waiting/);
  assert.equal(seen.length, 0);
  cleanup(c);
});

test('a throw in startRun frees the pick, running flag and pending jira for another slot', async () => {
  const c = setup('merged', { deps: { startRun: () => { throw new Error('boom'); } } });
  const coord = createCoordinator({ rootDir: c.rootDir, now: c.deps.now });
  c.deps.coord = coord;
  await runPass(c.deps);
  assert.equal(coord.tryBeginPick(2, 600000), true);
  assert.equal(coord.anyRunning(), false);
  assert.equal(coord.claimPendingJira(2), true);
  cleanup(c);
});

test('a merged pass asks for worktree cleanup, excluding its own slot from the held issues', async () => {
  const calls = [];
  const c = setup('merged', { deps: { cleanupWorktrees: (a) => calls.push(a) } });
  await runPass(c.deps);
  assert.equal(calls.length, 1);
  assert.deepEqual(calls[0].heldIssues, []);
  cleanup(c);
});

test('other outcomes do not trigger worktree cleanup', async () => {
  const calls = [];
  const c = setup('no-issue', { deps: { cleanupWorktrees: (a) => calls.push(a) } });
  await runPass(c.deps);
  assert.equal(calls.length, 0);
  cleanup(c);
});

test('a throwing worktree cleanup does not change the merged outcome', async () => {
  const c = setup('merged', { deps: { cleanupWorktrees: () => { throw new Error('boom'); } } });
  const r = await runPass(c.deps);
  assert.equal(r.action, 'ran');
  assert.equal(history.readHistory(c.rootDir)[0].outcome, 'merged');
  assert.equal(readJson(c.s1.status).state, 'idle');
  cleanup(c);
});

// ---- AHMS-245: two slots never work the same issue; the slot that started later stops ----

test('a duplicate pick: the later slot stops its own run, records no run for the issue, and looks for other work soon', async () => {
  const c = setup('hang', { deps: { slot: 2, env: { FAKE_MODE: 'hang', FAKE_ISSUE: 'AHMS-5' } } });
  const coord = createCoordinator({ rootDir: c.rootDir, now: c.deps.now });
  writeJson(c.s1.progress, { issue: 'AHMS-5', step: 2 });
  coord.setRunning(1, true); // slot 1 started first (same frozen clock: the higher slot number yields)
  c.deps.coord = coord;
  let handle;
  c.deps.onRunStart = (h) => { handle = h; };
  const r = await runPass(c.deps); // ends by itself: the run is killed, no manual kill
  assert.equal(r.action, 'ran');
  assert.ok(r.sleepMs <= 60000, 'does not sleep for the long after-run wait');
  assert.throws(() => process.kill(handle.pid, 0), 'the duplicate Claude process is gone');
  const st = readJson(slotPaths(c.rootDir, 2).status);
  assert.equal(st.state, 'idle');
  assert.match(st.message, /AHMS-5/);
  assert.match(st.message, /already/i);
  assert.match(st.message, /slot 1/);
  const runs = history.readHistory(c.rootDir);
  assert.equal(runs.length, 1);
  assert.equal(runs[0].outcome, 'stopped');
  assert.equal(runs[0].issue, null, 'the issue is not blamed or credited for the duplicate');
  assert.equal(history.failuresInRow(c.rootDir, 'AHMS-5'), 0);
  assert.equal(coord.anyRunning(), true, 'slot 1 is still marked running; only slot 2 was freed');
  cleanup(c);
});

test('a duplicate pick: the slot that started first keeps running and is not touched', async () => {
  const c = setup('hang', { deps: { slot: 1, env: { FAKE_MODE: 'hang', FAKE_ISSUE: 'AHMS-5' } } });
  let ct = new Date(2026, 0, 10, 10, 0, 0).getTime();
  const coord = createCoordinator({ rootDir: c.rootDir, now: () => new Date(ct) });
  writeJson(slotPaths(c.rootDir, 2).progress, { issue: 'AHMS-5', step: 2 });
  ct += 5000;
  coord.setRunning(2, true); // slot 2 started 5 s later than slot 1 will
  ct -= 5000;
  c.deps.coord = coord;
  let handle;
  c.deps.onRunStart = (h) => { handle = h; };
  const pass = runPass(c.deps);
  await new Promise((r) => setTimeout(r, 2500)); // two progress polls
  assert.doesNotThrow(() => process.kill(handle.pid, 0), 'the earlier slot is still running');
  assert.equal(readJson(c.s1.status).state, 'running');
  handle.kill();
  await pass;
  cleanup(c);
});

test('a duplicate pick: an issue held by an orphan run of a crashed runner also stops the new run', async () => {
  const c = setup('hang', { deps: { slot: 2, env: { FAKE_MODE: 'hang', FAKE_ISSUE: 'AHMS-5' } } });
  const coord = createCoordinator({ rootDir: c.rootDir, now: c.deps.now });
  coord.orphanIssues.push('AHMS-5');
  c.deps.coord = coord;
  const r = await runPass(c.deps);
  assert.equal(r.action, 'ran');
  assert.match(readJson(slotPaths(c.rootDir, 2).status).message, /already/i);
  assert.equal(history.readHistory(c.rootDir)[0].outcome, 'stopped');
  cleanup(c);
});

test('a duplicate pick that ends by itself first is not turned into a stop', async () => {
  const c = setup('merged', { deps: { slot: 2, env: { FAKE_MODE: 'merged', FAKE_ISSUE: 'AHMS-5' } } });
  const coord = createCoordinator({ rootDir: c.rootDir, now: c.deps.now });
  c.deps.coord = coord; // nothing else holds AHMS-5
  const r = await runPass(c.deps);
  assert.equal(r.action, 'ran');
  assert.equal(history.readHistory(c.rootDir)[0].outcome, 'merged');
  cleanup(c);
});
