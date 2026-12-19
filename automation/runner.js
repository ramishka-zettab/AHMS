'use strict';
const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const { execFileSync } = require('node:child_process');
const { paths, slotPaths, MAX_SLOTS, migrateSingleSlot, readJson, writeJson, loadSettings, getControl, setControl } = require('./lib/state');
const { releaseLock, defaultIsAlive, readPid } = require('./lib/lock');
const { readHistory, markReset, failuresInRow } = require('./lib/history');
const { createCoordinator } = require('./lib/slots');
const { resolveClaudeCommand } = require('./lib/claude-run');
const { runPass } = require('./lib/loop');
const { listQuestions } = require('./lib/needs-human');
const { createServer } = require('./lib/server');
const { detectTools } = require('./lib/tools');

const TOKEN_BYTES = 24;
const SLEEP_STEP_MS = 1000;
const GIT_PULL_TIMEOUT_MS = 60000;
const PAUSE_SLEEP_MS = 5000;
const ERROR_BACKOFF_MAX_MS = 5 * 60000;
const IDLE_ACTIONS = ['stopped', 'paused'];

function gitPull(repoDir) {
  try {
    execFileSync('git', ['pull', '--ff-only'], { cwd: repoDir, stdio: 'pipe', timeout: GIT_PULL_TIMEOUT_MS, windowsHide: true });
  } catch (err) {
    console.error(`git pull skipped: ${String(err.message).split('\n')[0]}`);
  }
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

  // The port is the one-runner mutex, so any lock file left behind is stale (for example a reused pid).
  // Take the lock once for the whole runner; passes no longer lock.
  fs.writeFileSync(p.lock, String(process.pid));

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
  // Start pressed after the check is a deliberate override (the pid may have been reused).
  const orphansBlock = () => {
    if (orphanPids.size === 0) return false;
    if (getControl(rootDir) !== 'run' && [...orphanPids.values()].some((pid) => isAlive(pid))) return true;
    orphanPids.clear();
    coord.orphanIssues.length = 0;
    return false;
  };

  const sleepInterruptible = async (ms) => {
    const startControl = getControl(rootDir);
    const end = Date.now() + ms;
    while (!stopped && Date.now() < end && getControl(rootDir) === startControl) {
      await new Promise((r) => setTimeout(r, Math.min(SLEEP_STEP_MS, Math.max(end - Date.now(), 0))));
    }
  };

  const runSlot = async (slot) => {
    let errorDelayMs = PAUSE_SLEEP_MS;
    while (!stopped && slot <= slotCount()) {
      if (orphansBlock()) { await sleepInterruptible(SLEEP_STEP_MS); continue; }
      let sleepMs = SLEEP_STEP_MS;
      let action = 'error';
      try {
        const settings = loadSettings(rootDir);
        const deps = {
          rootDir, now, settings, tools, slot, coord,
          claude: options.claude || resolveClaudeCommand(settings.claudeCmd),
          env: { ...options.env, ...(options.envForSlot ? options.envForSlot(slot) : {}) },
          answeredIssues: listQuestions(rootDir).filter((q) => q.answer !== null).map((q) => q.issue),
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
      // Stop or Pause pressed during the run: show it at once instead of after the long sleep.
      if (!IDLE_ACTIONS.includes(action) && action !== 'error' && getControl(rootDir) !== 'run') continue;
      await sleepInterruptible(sleepMs);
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
  });
}

module.exports = { main };
