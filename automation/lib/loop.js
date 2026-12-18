'use strict';
const fs = require('node:fs');
const path = require('node:path');
const { readJson, writeJson, paths, getControl } = require('./state');
const { acquireLock, releaseLock, readPid } = require('./lock');
const history = require('./history');
const claudeRun = require('./claude-run');

const PAUSE_SLEEP_MS = 5000;
const MAX_TIMER_MS = 2 ** 31 - 1; // setTimeout above this fires at once
const MIN_MS = 60000;
const KEEP_PENDING_AFTER = ['stopped', 'usage-limit', 'timeout'];
const COUNTED_FAILURES = ['failed', 'timeout'];
const RUN_OUTCOMES = ['merged', 'needs-human', 'no-issue', 'failed'];
const AUTOMATION_DIR = path.join(__dirname, '..');
const RUNS_DIR_NAME = 'ahms-runs'; // sibling of the runner folder; matches master-prompt.md

function buildPrompt(template, ctx) {
  const { skip, pendingJira, tools, answeredIssues, stateDir, needsHuman } = ctx;
  const list = (a) => (a.length ? a.join(', ') : 'none');
  const yn = (v) => (v ? 'available' : 'not available');
  return `${template.trimEnd()}

## Run context

- State folder (\`$RUNNER_STATE_DIR\`, absolute): ${stateDir || '(see the RUNNER_STATE_DIR environment variable)'}
- Needs-human file (\`$RUNNER_NEEDS_HUMAN\`, absolute): ${needsHuman || '(see the RUNNER_NEEDS_HUMAN environment variable)'}
- Skip list (do not pick these issues): ${list(skip)}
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
  const p = paths(rootDir);
  const startRun = deps.startRun || claudeRun.startRun;
  const automationDir = deps.automationDir || AUTOMATION_DIR;

  const setStatus = (state, extra = {}) => {
    const prev = readJson(p.status, {}) || {};
    const waitLeft = prev.usageResumeAt && new Date(prev.usageResumeAt).getTime() > deps.now().getTime();
    const status = { state, since: prev.state === state && prev.since ? prev.since : deps.now().toISOString(),
      issue: null, pid: null, usageResumeAt: waitLeft ? prev.usageResumeAt : null, message: '', ...extra };
    writeJson(p.status, status);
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

  const resumeAt = (readJson(p.status, {}) || {}).usageResumeAt;
  if (resumeAt && new Date(resumeAt).getTime() > deps.now().getTime()) {
    setStatus('waiting-usage', { usageResumeAt: resumeAt,
      message: `usage limit reached; resumes at ${new Date(resumeAt).toLocaleString()}` });
    return result('waiting-usage', new Date(resumeAt).getTime() - deps.now().getTime());
  }

  if (history.runsOn(rootDir, deps.now()) >= settings.maxRunsPerDay) {
    setStatus('idle', { message: `daily limit of ${settings.maxRunsPerDay} runs reached` });
    return result('limit', msUntilMidnight(deps.now()));
  }

  if (!acquireLock(p.lock)) {
    setStatus('error', {
      message: `lock held by pid ${readPid(p.lock)}; if no runner is running, delete automation/state/runner.lock`,
    });
    return result('locked', PAUSE_SLEEP_MS);
  }

  let startedAt = deps.now();
  let logFile = null;
  let started = false;
  try {
    // Old results first, so a failure below can never be blamed on the previous run's issue.
    removeFile(p.progress);
    removeFile(p.lastResult);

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
    const sentPending = history.getPendingJira(rootDir);
    const prompt = buildPrompt(template, {
      skip: history.getSkip(rootDir),
      pendingJira: sentPending,
      tools,
      answeredIssues: deps.answeredIssues || [],
      stateDir: p.stateDir,
      needsHuman: p.needsHuman,
    });

    startedAt = deps.now();
    started = true;
    logFile = path.join(p.logsDir, startedAt.toISOString().replace(/[:.]/g, '-') + '.log');
    const runnerDir = path.dirname(rootDir);
    const runsDir = path.join(path.dirname(runnerDir), RUNS_DIR_NAME);
    fs.mkdirSync(runsDir, { recursive: true });
    const handle = startRun({
      cmd: deps.claude.cmd,
      args: [...deps.claude.argsPrefix, ...claudeRun.buildArgs(settings, prompt, allowedTools, [runsDir], disallowedTools)],
      cwd: runnerDir,
      logFile,
      timeoutMs: minToMs(settings.runTimeoutMin),
      env: { ...process.env, ...(deps.env || {}), RUNNER_STATE_DIR: p.stateDir, RUNNER_NEEDS_HUMAN: p.needsHuman },
      now: startedAt,
    });
    setStatus('running', { pid: handle.pid, message: 'run in progress' });
    if (deps.onRunStart) deps.onRunStart(handle);
    const exit = await handle.done;

    const fresh = readJson(p.lastResult, null);
    const progress = readJson(p.progress, null);
    let outcome;
    let usageResume = null;
    if (exit.killed && !exit.timedOut) outcome = 'stopped';
    else if (exit.timedOut) outcome = 'timeout';
    else if (fresh && fresh.outcome) outcome = RUN_OUTCOMES.includes(fresh.outcome) ? fresh.outcome : 'failed';
    else if (exit.exitCode !== 0 && exit.usageLimitResetAt) {
      outcome = 'usage-limit';
      const reset = exit.usageLimitResetAt;
      usageResume = reset.getTime() > 0 ? reset : new Date(deps.now().getTime() + minToMs(settings.usageWaitMin));
    } else outcome = 'failed';

    const issue = (fresh && fresh.issue) || (progress && progress.issue) || null;
    // Only changes this run was told about, and only if it got far enough to apply them.
    if (fresh && !KEEP_PENDING_AFTER.includes(outcome)) history.removePendingJira(rootDir, sentPending);
    history.appendRun(rootDir, {
      issue, outcome, startedAt: startedAt.toISOString(), endedAt: deps.now().toISOString(), log: logFile,
    });
    if (issue && COUNTED_FAILURES.includes(outcome)
        && history.failuresInRow(rootDir, issue) >= settings.maxFailuresInRow) {
      history.addSkip(rootDir, issue);
      history.queueJira(rootDir, 'block', issue);
    }

    if (usageResume) {
      setStatus('waiting-usage', { usageResumeAt: usageResume.toISOString(),
        message: `usage limit reached; resumes at ${usageResume.toLocaleString()}` });
      return result('ran', usageResume.getTime() - deps.now().getTime());
    }
    setStatus('idle', { issue, outcome, message: `last run: ${issue || 'no issue'} ${outcome}` });
    const sleepMin = outcome === 'no-issue' ? settings.sleepNoIssueMin : settings.sleepAfterRunMin;
    return result('ran', minToMs(sleepMin));
  } catch (err) {
    const issue = started
      ? (readJson(p.lastResult, null) || {}).issue || (readJson(p.progress, null) || {}).issue || null
      : null;
    if (issue) {
      history.appendRun(rootDir, {
        issue, outcome: 'failed', startedAt: startedAt.toISOString(), endedAt: deps.now().toISOString(), log: logFile,
      });
    }
    setStatus('error', { issue, message: err.message });
    return result('ran', minToMs(settings.sleepAfterRunMin));
  } finally {
    releaseLock(p.lock);
  }
}

module.exports = { runPass, buildPrompt };
