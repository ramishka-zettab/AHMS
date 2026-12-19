'use strict';
const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const http = require('node:http');
const { execFileSync } = require('node:child_process');
const { paths, slotPaths, MAX_SLOTS, migrateSingleSlot, readJson, writeJson, loadSettings, getControl, setControl, getWake } = require('./lib/state');
const { releaseLock, defaultIsAlive, readPid } = require('./lib/lock');
const { readHistory, markReset, failuresInRow } = require('./lib/history');
const { createCoordinator } = require('./lib/slots');
const { resolveClaudeCommand } = require('./lib/claude-run');
const { runPass } = require('./lib/loop');
const { listQuestions } = require('./lib/needs-human');
const { createServer } = require('./lib/server');
const { detectTools } = require('./lib/tools');
const { cleanupRunWorktrees, runsDirFor } = require('./lib/worktrees');
const { latestOutcome } = require('./lib/history');

const TOKEN_BYTES = 24;
const SLEEP_STEP_MS = 1000;
const GIT_PULL_TIMEOUT_MS = 60000;
const PAUSE_SLEEP_MS = 5000;
const ERROR_BACKOFF_MAX_MS = 5 * 60000;
const LOCK_PROBE_TIMEOUT_MS = 2000;
const CLEANUP_INTERVAL_MS = 10 * 60000; // at most this often after ordinary passes (a merged pass cleans at once)
const IDLE_ACTIONS = ['stopped', 'paused'];

function gitPull(repoDir) {
  try {
    execFileSync('git', ['pull', '--ff-only'], { cwd: repoDir, stdio: 'pipe', timeout: GIT_PULL_TIMEOUT_MS, windowsHide: true });
  } catch (err) {
    console.error(`git pull skipped: ${String(err.message).split('\n')[0]}`);
  }
}

// True when something on this port answers like a runner dashboard.
function runnerAnswers(port) {
  return new Promise((resolve) => {
    const req = http.get({ host: '127.0.0.1', port, path: '/api/status', headers: { Host: `127.0.0.1:${port}` }, timeout: LOCK_PROBE_TIMEOUT_MS }, (res) => {
      res.resume();
      resolve(res.statusCode === 200);
    });
    req.on('timeout', () => { req.destroy(); resolve(false); });
    req.on('error', () => resolve(false));
  });
}

async function main(options = {}) {
  const rootDir = options.rootDir || __dirname;
  const p = paths(rootDir);
  const now = options.now || (() => new Date());

  if (!options.skipGitPull) gitPull(path.dirname(rootDir));
  fs.mkdirSync(p.stateDir, { recursive: true });
  const tools = detectTools(options.exec);
  const token = crypto.randomBytes(TOKEN_BYTES).toString('hex');

  const isAlive = options.isAlive || defaultIsAlive;
  const handles = new Map(); // slot -> running Claude handle
  let stopped = false;
  const killAll = () => { for (const h of handles.values()) h.kill(); };
  // Windows children outlive a crashed parent: never leave a Claude run behind on exit.
  const onExit = () => killAll();
  process.on('exit', onExit);
  const slotCount = () => {
    const n = Number(loadSettings(rootDir).parallelRuns);
    return Math.min(Math.max(Number.isInteger(n) ? n : MAX_SLOTS, 1), MAX_SLOTS);
  };
  const orphanPids = new Map(); // slot -> pid of a Claude run left by a previous runner
  let coord = null;
  const controller = {
    stopNow() {
      setControl(rootDir, 'stop');
      killAll();
    },
    slotCount,
    reset() {
      if (coord.anyRunning() || [...orphanPids.values()].some((pid) => isAlive(pid))) throw Object.assign(new Error('a run is going; stop it first'), { code: 'BUSY' });
      const since = now().toISOString();
      for (let slot = 1; slot <= MAX_SLOTS; slot++) {
        const sp = slotPaths(rootDir, slot);
        fs.mkdirSync(sp.dir, { recursive: true });
        writeJson(sp.status, { state: 'stopped', since, issue: null, pid: null, message: 'reset' });
        fs.rmSync(sp.progress, { force: true });
        fs.rmSync(sp.lastResult, { force: true });
      }
      fs.rmSync(p.usageWait, { force: true });
      orphanPids.clear();
      coord.orphanIssues.length = 0;
      const issues = new Set(readHistory(rootDir).map((r) => r.issue).filter(Boolean));
      for (const issue of issues) if (failuresInRow(rootDir, issue) > 0) markReset(rootDir, issue, now());
      const lockPid = readPid(p.lock);
      if (lockPid !== null && lockPid !== process.pid) fs.rmSync(p.lock, { force: true });
      setControl(rootDir, 'stop');
    },
  };

  migrateSingleSlot(rootDir);
  coord = createCoordinator({ rootDir, now });

  // Removes worktrees of merged runs under ../ahms-runs. Errors are logged, never thrown; one cleanup at a time.
  const runnerDir = path.dirname(rootDir);
  const cleanupFn = options.cleanupWorktrees || cleanupRunWorktrees;
  let cleaning = false;
  let lastCleanup = 0;
  const cleanupWorktrees = ({ heldIssues } = {}) => {
    if (cleaning) return;
    cleaning = true;
    try {
      cleanupFn({
        runnerDir, runsDir: runsDirFor(runnerDir), latestOutcome: (issue) => latestOutcome(rootDir, issue),
        heldIssues: heldIssues || coord.takenIssues(0), now, log: (m) => console.log(m),
      });
    } catch (err) {
      console.error(`worktree cleanup failed: ${err.message}`);
    } finally {
      cleaning = false;
      lastCleanup = Date.now();
    }
  };

  const startup = loadSettings(rootDir);
  const port = options.port !== undefined ? options.port : startup.port;
  const server = createServer({ rootDir, port, token, controller, coord });
  await new Promise((resolve, reject) => {
    server.once('error', reject);
    server.once('listening', () => { server.off('error', reject); resolve(); });
  }).catch((err) => {
    console.error(err.code === 'EADDRINUSE'
      ? `Port ${port} is already in use. Is another runner running? Change "port" in state/settings.json.`
      : `Dashboard failed to start: ${err.message}`);
    process.exit(1);
  });
  server.on('error', (err) => console.error(`Dashboard error: ${err.message}`));
  console.log(`AHMS runner dashboard: http://127.0.0.1:${server.address().port}`);

  // The lock holds "<pid> <port>". A lock whose pid is alive and whose port still answers is a live runner on
  // this folder (the port in settings may have changed, so the port alone is not a mutex): refuse to start.
  // Any other lock (dead pid, no port, silent port) is stale and is overwritten.
  const existing = readPid(p.lock);
  if (existing !== null && existing !== process.pid && isAlive(existing)) {
    const oldPort = Number.parseInt((fs.readFileSync(p.lock, 'utf8').trim().split(/\s+/)[1]) || '', 10);
    if (Number.isInteger(oldPort) && await runnerAnswers(oldPort)) {
      process.off('exit', onExit);
      await new Promise((resolve) => { server.close(resolve); server.closeAllConnections(); });
      throw new Error(`another runner (pid ${existing}) is already using this folder on port ${oldPort}`);
    }
  }
  fs.writeFileSync(p.lock, `${process.pid} ${server.address().port}`);

  // A Claude run from a previous (crashed) runner may still be going: do not start a second one.
  for (let slot = 1; slot <= MAX_SLOTS; slot++) {
    const sp = slotPaths(rootDir, slot);
    const prev = readJson(sp.status, {}) || {};
    if (prev.state === 'running' && Number.isInteger(prev.pid) && prev.pid !== process.pid && isAlive(prev.pid)) {
      orphanPids.set(slot, prev.pid);
      const progress = readJson(sp.progress, null);
      const issue = (progress && progress.issue) || prev.issue;
      if (issue) coord.orphanIssues.push(issue);
      setControl(rootDir, 'stop');
      writeJson(sp.status, { state: 'error', since: now().toISOString(), issue: null, pid: null, usageResumeAt: null,
        message: `previous Claude run (pid ${prev.pid}) still running; if no Claude run is really going, press Start (or delete automation/state/slots/${slot}/status.json)` });
    }
  }
  cleanupWorktrees(); // after the orphan check, so issues of a run left by a crashed runner count as held
  // Start pressed after the check is a deliberate override (the pid may have been reused).
  const orphansBlock = () => {
    if (orphanPids.size === 0) return false;
    if (getControl(rootDir) !== 'run' && [...orphanPids.values()].some((pid) => isAlive(pid))) return true;
    orphanPids.clear();
    coord.orphanIssues.length = 0;
    return false;
  };

  // Sleeps up to `ms`; ends early when the control command changes or the wake counter moves
  // (Start/Resume, an answer, Retry). `sinceWake` lets a pass start counting before it ran.
  const sleepInterruptible = async (ms, sinceWake = getWake(rootDir)) => {
    const startControl = getControl(rootDir);
    const end = Date.now() + ms;
    while (!stopped && Date.now() < end && getControl(rootDir) === startControl && getWake(rootDir) === sinceWake) {
      await new Promise((r) => setTimeout(r, Math.min(SLEEP_STEP_MS, Math.max(end - Date.now(), 0))));
    }
  };

  // The dashboard shows "Sleeping, next check in N min": record when this slot will look again.
  const markNextCheck = (slot, ms) => {
    const sp = slotPaths(rootDir, slot);
    const st = readJson(sp.status, null);
    if (st && st.state !== 'running') writeJson(sp.status, { ...st, nextCheckAt: new Date(Date.now() + ms).toISOString() });
  };

  const runSlot = async (slot) => {
    let errorDelayMs = PAUSE_SLEEP_MS;
    while (!stopped && slot <= slotCount()) {
      if (orphansBlock()) { await sleepInterruptible(SLEEP_STEP_MS); continue; }
      let sleepMs = SLEEP_STEP_MS;
      let action = 'error';
      const wakeBefore = getWake(rootDir); // a wake during the run also skips the sleep after it
      try {
        const settings = loadSettings(rootDir);
        const deps = {
          rootDir, now, settings, tools, slot, coord,
          claude: options.claude || resolveClaudeCommand(settings.claudeCmd),
          env: { ...options.env, ...(options.envForSlot ? options.envForSlot(slot) : {}) },
          answeredIssues: listQuestions(rootDir).filter((q) => q.answer !== null).map((q) => q.issue),
          cleanupWorktrees,
          onRunStart: (handle) => { handles.set(slot, handle); },
        };
        const r = await runPass(deps);
        sleepMs = r.sleepMs;
        action = r.action;
        errorDelayMs = PAUSE_SLEEP_MS;
      } catch (err) {
        console.error(`runner pass error (slot ${slot}): ${err.message}`);
        sleepMs = errorDelayMs;
        errorDelayMs = Math.min(errorDelayMs * 2, ERROR_BACKOFF_MAX_MS);
      }
      handles.delete(slot);
      if (Date.now() - lastCleanup >= CLEANUP_INTERVAL_MS) cleanupWorktrees();
      // Stop or Pause pressed during the run: show it at once instead of after the long sleep.
      if (!IDLE_ACTIONS.includes(action) && action !== 'error' && getControl(rootDir) !== 'run') continue;
      if (!IDLE_ACTIONS.includes(action) && sleepMs > PAUSE_SLEEP_MS) markNextCheck(slot, sleepMs);
      await sleepInterruptible(sleepMs, wakeBefore);
    }
  };

  // Supervisor: start a loop for every slot up to parallelRuns. A loop leaves by itself after a pass
  // when parallelRuns drops below its number; it never kills a run.
  const loops = new Map(); // slot -> promise
  const supervise = () => {
    if (stopped) return;
    const n = slotCount();
    for (let slot = 1; slot <= n; slot++) {
      if (loops.has(slot)) continue;
      loops.set(slot, runSlot(slot).finally(() => loops.delete(slot)));
    }
  };
  supervise();
  const supervisor = setInterval(supervise, SLEEP_STEP_MS);

  const stop = async () => {
    stopped = true;
    clearInterval(supervisor);
    process.off('exit', onExit);
    killAll();
    await Promise.all([...loops.values()]);
    releaseLock(p.lock);
    if (server.listening) await new Promise((resolve) => { server.close(resolve); server.closeAllConnections(); });
  };

  return { server, stop, controller, coord };
}

if (require.main === module) {
  main().then(({ stop }) => {
    const shutdown = () => stop().finally(() => process.exit(0));
    process.on('SIGINT', shutdown);
    process.on('SIGTERM', shutdown);
  }, (err) => {
    console.error(err.message);
    process.exit(1);
  });
}

module.exports = { main };
