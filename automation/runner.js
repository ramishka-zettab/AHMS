'use strict';
const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const { execFileSync } = require('node:child_process');
const { paths, slotPaths, migrateSingleSlot, readJson, writeJson, loadSettings, getControl, setControl } = require('./lib/state');
const { releaseLock, defaultIsAlive } = require('./lib/lock');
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
  let current = null;
  let stopped = false;
  // Windows children outlive a crashed parent: never leave a Claude run behind on exit.
  const onExit = () => { if (current) current.kill(); };
  process.on('exit', onExit);
  const controller = {
    stopNow() {
      setControl(rootDir, 'stop');
      if (current) current.kill();
    },
  };

  const startup = loadSettings(rootDir);
  const port = options.port !== undefined ? options.port : startup.port;
  const server = createServer({ rootDir, port, token, controller });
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
  migrateSingleSlot(rootDir);
  const coord = createCoordinator({ rootDir, now });
  const sp1 = slotPaths(rootDir, 1);

  // A Claude run from a previous (crashed) runner may still be going: do not start a second one.
  let orphanPid = null;
  const prevStatus = readJson(sp1.status, {}) || {};
  if (prevStatus.state === 'running' && Number.isInteger(prevStatus.pid) && prevStatus.pid !== process.pid && isAlive(prevStatus.pid)) {
    orphanPid = prevStatus.pid;
    setControl(rootDir, 'stop');
    writeJson(sp1.status, { state: 'error', since: now().toISOString(), issue: null, pid: null, usageResumeAt: null,
      message: `previous Claude run (pid ${orphanPid}) still running; if no Claude run is really going, press Start (or delete automation/state/status.json)` });
  }

  const sleepInterruptible = async (ms) => {
    const startControl = getControl(rootDir);
    const end = Date.now() + ms;
    while (!stopped && Date.now() < end && getControl(rootDir) === startControl) {
      await new Promise((r) => setTimeout(r, Math.min(SLEEP_STEP_MS, Math.max(end - Date.now(), 0))));
    }
  };

  const loop = (async () => {
    let errorDelayMs = PAUSE_SLEEP_MS;
    while (!stopped) {
      if (orphanPid) {
        // Start pressed after the check is a deliberate override (the pid may have been reused).
        if (getControl(rootDir) !== 'run' && isAlive(orphanPid)) { await sleepInterruptible(SLEEP_STEP_MS); continue; }
        orphanPid = null;
      }
      let sleepMs = SLEEP_STEP_MS;
      let action = 'error';
      try {
        const settings = loadSettings(rootDir);
        const deps = {
          rootDir, now, settings, tools, slot: 1, coord,
          claude: options.claude || resolveClaudeCommand(settings.claudeCmd),
          env: options.env,
          answeredIssues: listQuestions(rootDir).filter((q) => q.answer !== null).map((q) => q.issue),
          onRunStart: (handle) => { current = handle; },
        };
        const r = await runPass(deps);
        sleepMs = r.sleepMs;
        action = r.action;
        errorDelayMs = PAUSE_SLEEP_MS;
      } catch (err) {
        console.error(`runner pass error: ${err.message}`);
        sleepMs = errorDelayMs;
        errorDelayMs = Math.min(errorDelayMs * 2, ERROR_BACKOFF_MAX_MS);
      }
      current = null;
      // Stop or Pause pressed during the run: show it at once instead of after the long sleep.
      if (!IDLE_ACTIONS.includes(action) && action !== 'error' && getControl(rootDir) !== 'run') continue;
      await sleepInterruptible(sleepMs);
    }
  })();

  const stop = async () => {
    stopped = true;
    process.off('exit', onExit);
    if (current) current.kill();
    await loop;
    releaseLock(p.lock);
    if (server.listening) await new Promise((resolve) => { server.close(resolve); server.closeAllConnections(); });
  };

  return { server, stop };
}

if (require.main === module) {
  main().then(({ stop }) => {
    const shutdown = () => stop().finally(() => process.exit(0));
    process.on('SIGINT', shutdown);
    process.on('SIGTERM', shutdown);
  });
}

module.exports = { main };
