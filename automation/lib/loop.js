'use strict';
const fs = require('node:fs');
const path = require('node:path');
const { readJson, writeJson, paths, slotPaths, getControl, MAX_SLOTS } = require('./state');
const { createCoordinator } = require('./slots');
const history = require('./history');
const claudeRun = require('./claude-run');
const { RUNS_DIR_NAME } = require('./worktrees');
const { hookSettings } = require('../artifact-guard');

const PAUSE_SLEEP_MS = 5000;
const PROGRESS_POLL_MS = 1000;
const DUPLICATE_RETRY_MS = 30000; // after stopping a duplicate run, look for other work again after this
const MAX_TIMER_MS = 2 ** 31 - 1; // setTimeout above this fires at once
const MIN_MS = 60000;
const KEEP_PENDING_AFTER = ['stopped', 'usage-limit', 'timeout'];
const COUNTED_FAILURES = ['failed', 'timeout'];
const RUN_OUTCOMES = ['merged', 'needs-human', 'no-issue', 'failed'];
const AUTOMATION_DIR = path.join(__dirname, '..');
// Claude Code offers the Artifact tool only when it thinks the desktop app started it (AHMS-233).
const ARTIFACT_ENTRYPOINT = 'claude-desktop';

function buildPrompt(template, ctx) {
  const { skip, pendingJira, tools, answeredIssues, stateDir, needsHuman, slotDir } = ctx;
  const takenIssues = ctx.takenIssues || [];
  const list = (a) => (a.length ? a.join(', ') : 'none');
  const yn = (v) => (v ? 'available' : 'not available');
  return `${template.trimEnd()}

## Run context

- State folder (\`$RUNNER_STATE_DIR\`, absolute): ${stateDir || '(see the RUNNER_STATE_DIR environment variable)'}
- Slot folder (\`$RUNNER_SLOT_DIR\`, absolute): ${slotDir || '(see the RUNNER_SLOT_DIR environment variable)'}
- Needs-human file (\`$RUNNER_NEEDS_HUMAN\`, absolute): ${needsHuman || '(see the RUNNER_NEEDS_HUMAN environment variable)'}
- Skip list (do not pick these issues): ${list(skip)}
- Issues taken by other slots (do not pick or resume these): ${list(takenIssues)}
- Issues answered by the user in needs-human.md (read the answer, then continue them): ${list(answeredIssues)}
- Label changes to apply in Jira before picking an issue:
  - Add the \`runner-blocked\` label and a comment saying why to: ${list(pendingJira.block)}
  - Remove the \`runner-blocked\` label from: ${list(pendingJira.unblock)}
- Build tools on this PC:
  - git: ${yn(tools.gitOk)}
  - gh: ${yn(tools.ghOk)}
  - java: ${yn(tools.java)}
  - docker: ${yn(tools.docker)}
  - wsl: ${yn(tools.wsl)}
`;
}

// minutes -> ms, capped so a hand-edited settings.json cannot overflow a timer
const minToMs = (min) => Math.min(min * MIN_MS, MAX_TIMER_MS);

function msUntilMidnight(now) {
  const next = new Date(now);
  next.setHours(24, 0, 0, 0);
  return next.getTime() - now.getTime();
}

function removeFile(file) {
  fs.rmSync(file, { force: true });
}

async function runPass(deps) {
  const { rootDir, settings, tools } = deps;
  const slot = deps.slot || 1;
  const coord = deps.coord || createCoordinator({ rootDir, now: deps.now });
  const p = paths(rootDir);
  const sp = slotPaths(rootDir, slot);
  const startRun = deps.startRun || claudeRun.startRun;
  const automationDir = deps.automationDir || AUTOMATION_DIR;

  // The shared usage wait (all slots); a past or unreadable resumeAt is ignored.
  const pendingUsageWait = () => {
    const at = (readJson(p.usageWait, {}) || {}).resumeAt;
    const d = at ? new Date(at) : null;
    return d && d.getTime() > deps.now().getTime() ? d : null;
  };
  const setStatus = (state, extra = {}) => {
    const prev = readJson(sp.status, {}) || {};
    const wait = pendingUsageWait();
    const status = { state, since: prev.state === state && prev.since ? prev.since : deps.now().toISOString(),
      issue: null, pid: null, usageResumeAt: wait ? wait.toISOString() : null, message: '', ...extra };
    writeJson(sp.status, status);
    if (deps.onState) deps.onState(status);
  };
  const result = (action, sleepMs) => ({ action, sleepMs: Math.min(sleepMs, MAX_TIMER_MS) });

  const control = getControl(rootDir);
  if (control === 'stop') {
    setStatus('stopped');
    return result('stopped', PAUSE_SLEEP_MS);
  }
  if (control === 'pause') {
    setStatus('paused');
    return result('paused', PAUSE_SLEEP_MS);
  }

  const resumeAt = pendingUsageWait();
  if (resumeAt) {
    setStatus('waiting-usage', { message: `usage limit reached; resumes at ${resumeAt.toLocaleString()}` });
    return result('waiting-usage', resumeAt.getTime() - deps.now().getTime());
  }

  const doneToday = history.runsOn(rootDir, deps.now());
  if (doneToday >= settings.maxRunsPerDay) {
    setStatus('idle', { message: `daily limit of ${settings.maxRunsPerDay} runs reached` });
    return result('limit', msUntilMidnight(deps.now()));
  }
  if (doneToday + coord.runningCount() >= settings.maxRunsPerDay) {
    // Runs in progress may still fail or end, so look again soon instead of sleeping until midnight.
    const last = readJson(sp.status, {}) || {};
    setStatus('idle', { issue: last.issue || null, outcome: last.outcome,
      message: 'daily limit reached by runs in progress; waiting' });
    return result('waiting-limit', PAUSE_SLEEP_MS);
  }

  if (!coord.tryBeginPick(slot, minToMs(settings.pickTimeoutMin))) {
    const last = readJson(sp.status, {}) || {};
    setStatus('idle', { issue: last.issue || null, outcome: last.outcome,
      message: 'waiting for another slot to pick its issue' });
    return result('waiting-pick', PAUSE_SLEEP_MS);
  }

  let startedAt = deps.now();
  let logFile = null;
  let started = false;
  let holdsJira = false;
  let poll = null;
  let duplicate = null; // { issue, holder } once this run is found to duplicate another slot's issue
  try {
    // Old results first, so a failure below can never be blamed on the previous run's issue.
    removeFile(sp.progress);
    removeFile(sp.lastResult);

    let template;
    let allowedTools;
    let disallowedTools;
    try {
      template = fs.readFileSync(path.join(automationDir, 'master-prompt.md'), 'utf8');
      allowedTools = JSON.parse(fs.readFileSync(path.join(automationDir, 'allowed-tools.json'), 'utf8'));
      disallowedTools = JSON.parse(fs.readFileSync(path.join(automationDir, 'disallowed-tools.json'), 'utf8'));
      if (!Array.isArray(disallowedTools)) throw new Error('disallowed-tools.json must be a JSON list');
    } catch (err) {
      throw new Error(`cannot read master-prompt.md, allowed-tools.json or disallowed-tools.json: ${err.message}`);
    }
    holdsJira = coord.claimPendingJira(slot);
    const sentPending = holdsJira ? history.getPendingJira(rootDir) : { block: [], unblock: [] };
    const prompt = buildPrompt(template, {
      skip: history.getSkip(rootDir),
      takenIssues: coord.takenIssues(slot),
      slotDir: sp.dir,
      pendingJira: sentPending,
      tools,
      answeredIssues: deps.answeredIssues || [],
      stateDir: p.stateDir,
      needsHuman: p.needsHuman,
    });

    coord.setRunning(slot, true);
    startedAt = deps.now();
    started = true;
    logFile = path.join(p.logsDir, `${startedAt.toISOString().replace(/[:.]/g, '-')}-s${slot}.log`);
    const runnerDir = path.dirname(rootDir);
    const runsDir = path.join(path.dirname(runnerDir), RUNS_DIR_NAME);
    fs.mkdirSync(runsDir, { recursive: true });
    const handle = startRun({
      cmd: deps.claude.cmd,
      args: [...deps.claude.argsPrefix, ...claudeRun.buildArgs(settings, prompt, allowedTools, [runsDir], disallowedTools,
        hookSettings(path.join(automationDir, 'artifact-guard.js'), process.execPath))],
      cwd: runnerDir,
      logFile,
      timeoutMs: minToMs(settings.runTimeoutMin),
      env: { ...process.env, ...(deps.env || {}), RUNNER_STATE_DIR: p.stateDir, RUNNER_SLOT_DIR: sp.dir, RUNNER_NEEDS_HUMAN: p.needsHuman, CLAUDE_CODE_ENTRYPOINT: ARTIFACT_ENTRYPOINT },
      now: startedAt,
    });
    const runningStatus = (message) => setStatus('running', { pid: handle.pid, message });
    runningStatus('run in progress');
    if (deps.onRunStart) deps.onRunStart(handle);
    // Once the run names its issue the pick is over. If another slot already holds that issue, the slot that
    // started later stops its own run (the earlier one is not touched).
    poll = setInterval(() => {
      try {
        if (duplicate) return;
        const issue = (readJson(sp.progress, null) || {}).issue;
        if (!issue) return;
        coord.endPick(slot);
        const holder = coord.holderOf(issue, slot);
        if (holder === null || !coord.mustYield(slot, holder)) return;
        duplicate = { issue, holder };
        handle.kill();
      } catch { /* a read race: try again next tick */ }
    }, PROGRESS_POLL_MS);
    const exit = await handle.done;
    clearInterval(poll);
    poll = null;
    if (duplicate) {
      // Not this issue's run: nothing is recorded against it, and the slot looks for other work soon.
      history.appendRun(rootDir, { issue: null, outcome: 'stopped', slot, startedAt: startedAt.toISOString(), endedAt: deps.now().toISOString(), log: logFile });
      setStatus('idle', { outcome: 'stopped',
        message: `stopped: ${duplicate.issue} is already being worked on by ${duplicate.holder === 'orphan' ? 'a run left by an earlier runner' : `slot ${duplicate.holder}`}` });
      return result('ran', DUPLICATE_RETRY_MS);
    }

    const fresh = readJson(sp.lastResult, null);
    const progress = readJson(sp.progress, null);
    let outcome;
    let usageResume = null;
    if (exit.killed && !exit.timedOut) outcome = 'stopped';
    else if (exit.timedOut) outcome = 'timeout';
    else if (fresh && fresh.outcome) outcome = RUN_OUTCOMES.includes(fresh.outcome) ? fresh.outcome : 'failed';
    else if (exit.usageLimitResetAt && (exit.exitCode !== 0 || exit.usageLimitStrict)) { // exit 0 only counts for the strict plan-limit wording
      outcome = 'usage-limit';
      const reset = exit.usageLimitResetAt;
      usageResume = reset.getTime() > 0 ? reset : new Date(deps.now().getTime() + minToMs(settings.usageWaitMin));
    } else outcome = 'failed';

    const issue = (fresh && fresh.issue) || (progress && progress.issue) || null;
    // Only changes this run was told about, and only if it got far enough to apply them.
    if (holdsJira && fresh && !KEEP_PENDING_AFTER.includes(outcome)) history.removePendingJira(rootDir, sentPending);
    history.appendRun(rootDir, {
      issue, outcome, slot, startedAt: startedAt.toISOString(), endedAt: deps.now().toISOString(), log: logFile,
    });
    // A merged run's worktree is no longer needed. Cleanup must never change the outcome or fail the pass.
    if (outcome === 'merged' && issue && deps.cleanupWorktrees) {
      try { deps.cleanupWorktrees({ heldIssues: coord.takenIssues(slot) }); } catch { /* cleanup logs its own errors */ }
    }
    if (issue && COUNTED_FAILURES.includes(outcome)
        && history.failuresInRow(rootDir, issue) >= settings.maxFailuresInRow) {
      history.addSkip(rootDir, issue);
      history.queueJira(rootDir, 'block', issue);
    }

    if (usageResume) {
      const existing = pendingUsageWait();
      const resumeDate = existing && existing.getTime() > usageResume.getTime() ? existing : usageResume;
      writeJson(p.usageWait, { resumeAt: resumeDate.toISOString() });
      setStatus('waiting-usage', {
        message: `usage limit reached; resumes at ${resumeDate.toLocaleString()}` });
      return result('ran', resumeDate.getTime() - deps.now().getTime());
    }
    setStatus('idle', { issue, outcome, message: `last run: ${issue || 'no issue'} ${outcome}` });
    const sleepMin = outcome === 'no-issue' ? settings.sleepNoIssueMin : settings.sleepAfterRunMin;
    return result('ran', minToMs(sleepMin));
  } catch (err) {
    const issue = started
      ? (readJson(sp.lastResult, null) || {}).issue || (readJson(sp.progress, null) || {}).issue || null
      : null;
    if (issue) {
      history.appendRun(rootDir, {
        issue, outcome: 'failed', slot, startedAt: startedAt.toISOString(), endedAt: deps.now().toISOString(), log: logFile,
      });
    }
    setStatus('error', { issue, message: err.message });
    return result('ran', minToMs(settings.sleepAfterRunMin));
  } finally {
    if (poll) clearInterval(poll);
    coord.endPick(slot);
    coord.setRunning(slot, false);
    if (holdsJira) coord.releasePendingJira(slot);
  }
}

module.exports = { runPass, buildPrompt };
