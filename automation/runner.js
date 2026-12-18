'use strict';
const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const { execFileSync } = require('node:child_process');
const { paths, loadSettings, getControl, setControl } = require('./lib/state');
const { releaseLock } = require('./lib/lock');
const { resolveClaudeCommand } = require('./lib/claude-run');
const { runPass } = require('./lib/loop');
const { listQuestions } = require('./lib/needs-human');
const { createServer } = require('./lib/server');
const { detectTools } = require('./lib/tools');

const TOKEN_BYTES = 24;
const SLEEP_STEP_MS = 1000;
const GIT_PULL_TIMEOUT_MS = 60000;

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

  let current = null;
  let stopped = false;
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

  const sleepInterruptible = async (ms) => {
    const startControl = getControl(rootDir);
    const end = Date.now() + ms;
    while (!stopped && Date.now() < end && getControl(rootDir) === startControl) {
      await new Promise((r) => setTimeout(r, Math.min(SLEEP_STEP_MS, Math.max(end - Date.now(), 0))));
    }
  };

  const loop = (async () => {
    while (!stopped) {
      let sleepMs = SLEEP_STEP_MS;
      try {
        const settings = loadSettings(rootDir);
        const deps = {
          rootDir, now, settings, tools,
          claude: options.claude || resolveClaudeCommand(settings.claudeCmd),
          env: options.env,
          answeredIssues: listQuestions(rootDir).filter((q) => q.answer !== null).map((q) => q.issue),
          onRunStart: (handle) => { current = handle; },
        };
        sleepMs = (await runPass(deps)).sleepMs;
      } catch (err) {
        console.error(`runner pass error: ${err.message}`);
      }
      current = null;
      await sleepInterruptible(sleepMs);
    }
  })();

  const stop = async () => {
    stopped = true;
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
