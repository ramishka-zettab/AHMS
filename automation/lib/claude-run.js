'use strict';
const fs = require('node:fs');
const path = require('node:path');
const { spawn } = require('node:child_process');

const TAIL_BYTES = 64 * 1024;
const USAGE_SCAN_CHARS = 4 * 1024; // the CLI's own final error; earlier text is the model's and the issue's
// "You've hit your 5-hour limit" / "hit your weekly limit" (plan limit), the older wording, or a 429 result line
const STRICT_USAGE_RE = /\bhit your\b[^\n"]{0,40}?\blimit\b|"api_error_status"\s*:\s*429\b/i;
const USAGE_RE = new RegExp(`usage limit|rate limit|${STRICT_USAGE_RE.source}`, 'i');
const ISO_RE = /resets?\b[^\n\d]*(\d{4}-\d{2}-\d{2}T[\d:.]+(?:Z|[+-]\d{2}:?\d{2})?)/i;
const CLOCK_RE = /resets?\s+(?:at\s+)?(\d{1,2})(?::(\d{2}))?\s*(am|pm)?\b/i;

// addDirs: extra folders the run may work in (its git worktrees live outside the runner folder)
// hookSettingsJson: settings JSON (hooks) passed with --settings, e.g. the artifact read-only guard
function buildArgs(settings, promptText, allowedTools, addDirs = [], disallowedTools = [], hookSettingsJson = null) {
  const denied = disallowedTools.length ? ['--disallowedTools', ...disallowedTools] : [];
  const extra = addDirs.length ? ['--add-dir', ...addDirs] : [];
  const hooks = hookSettingsJson ? ['--settings', hookSettingsJson] : [];
  return ['-p', promptText, '--model', settings.model, '--allowedTools', ...allowedTools, ...denied, ...extra, ...hooks,
    '--output-format', 'stream-json', '--verbose'];
}

// Returns null (no usage-limit text), new Date(0) (limit hit, reset time unknown),
// or the Date at which the limit resets.
function detectUsageLimit(fullText, now) {
  const text = fullText.slice(-USAGE_SCAN_CHARS);
  if (!USAGE_RE.test(text)) return null;
  const iso = ISO_RE.exec(text);
  if (iso) {
    const d = new Date(iso[1]);
    if (!Number.isNaN(d.getTime())) return d;
  }
  const clock = CLOCK_RE.exec(text);
  // a bare number ("resets 5 ...") is not a clock time: need minutes or am/pm
  if (clock && (clock[2] !== undefined || clock[3])) {
    let h = Number(clock[1]);
    const m = Number(clock[2] || 0);
    const meridiem = clock[3] && clock[3].toLowerCase();
    const valid = meridiem ? h >= 1 && h <= 12 : h < 24;
    if (meridiem) h = (h % 12) + (meridiem === 'pm' ? 12 : 0);
    if (valid && m < 60) {
      const d = new Date(now);
      d.setHours(h, m, 0, 0);
      if (d.getTime() <= now.getTime()) d.setDate(d.getDate() + 1);
      return d;
    }
  }
  return new Date(0);
}

// True when one stream-json line has "is_error":true and either the plan-limit wording or a
// 429 status. Prose (even "hit your daily limit") on a normal result line, or "rate limit"
// anywhere, is not enough: only this counts when the run exits 0.
const ERROR_LINE_RE = /"is_error"\s*:\s*true/;
function isStrictUsageLimit(fullText) {
  return fullText.slice(-USAGE_SCAN_CHARS).split('\n')
    .some((line) => ERROR_LINE_RE.test(line) && STRICT_USAGE_RE.test(line));
}

function killTree(pid) {
  if (process.platform === 'win32') {
    // "process not found" just means it already exited; ignore the result. Not spawnSync: taskkill can take
    // seconds on a busy machine, and waiting for it froze the dashboard and every slot loop (Force stop felt dead).
    const killer = spawn('taskkill', ['/PID', String(pid), '/T', '/F'], { windowsHide: true, stdio: 'ignore' });
    killer.on('error', () => {});
  } else {
    try { process.kill(-pid, 'SIGKILL'); } catch { /* already gone */ }
  }
}

function startRun({ cmd, args, cwd, logFile, timeoutMs, env, now }) {
  fs.mkdirSync(path.dirname(logFile), { recursive: true });
  const log = fs.createWriteStream(logFile, { flags: 'a' });
  const child = spawn(cmd, args, {
    cwd,
    env,
    shell: false,
    windowsHide: true,
    detached: process.platform !== 'win32', // own process group so kill(-pid) reaches children
    stdio: ['ignore', 'pipe', 'pipe'],
  });

  let tail = '';
  let killed = false;
  let timedOut = false;
  let logError = null;
  // A log write failure must not crash the runner: keep the run going and record it.
  log.on('error', (err) => {
    if (!logError) {
      logError = err.message;
      tail += `\n[log error] ${err.message}\n`;
    }
  });
  const onData = (chunk) => {
    if (!log.destroyed) log.write(chunk);
    tail = (tail + chunk.toString('utf8')).slice(-TAIL_BYTES);
  };
  child.stdout.on('data', onData);
  child.stderr.on('data', onData);

  const kill = () => {
    killed = true;
    killTree(child.pid);
  };
  const timer = timeoutMs > 0 ? setTimeout(() => { timedOut = true; kill(); }, timeoutMs) : null;

  const done = new Promise((resolve) => {
    let settled = false;
    const finish = (exitCode) => {
      if (settled) return;
      settled = true;
      clearTimeout(timer);
      const resolveNow = () => resolve({
        exitCode,
        timedOut,
        killed,
        logError,
        usageLimitResetAt: detectUsageLimit(tail, now || new Date()),
        usageLimitStrict: isStrictUsageLimit(tail),
      });
      if (log.destroyed) resolveNow();
      else log.end((err) => { if (err && !logError) logError = err.message; resolveNow(); });
    };
    child.on('error', (err) => {
      tail += `\n[spawn error] ${err.message}\n`;
      if (!log.destroyed) log.write(`\n[spawn error] ${err.message}\n`);
      finish(null);
    });
    child.on('close', (code) => finish(code));
  });

  return { pid: child.pid, done, kill };
}

// On Windows an npm-installed `claude` is a .cmd shim that cannot be spawned without a shell.
// This looks `cmd` up on PATH; a real .exe is returned by full path, a .cmd shim is unwrapped
// to `node <cli.js>` when the shim names one, otherwise returned by full path (a .cmd then
// needs shell:true, which startRun does not use). Not found: returned unchanged.
function resolveClaudeCommand(cmd, env = process.env) {
  if (process.platform !== 'win32' || path.extname(cmd)) return { cmd, argsPrefix: [] };
  const exts = (env.PATHEXT || '.COM;.EXE;.BAT;.CMD').split(';').filter(Boolean);
  for (const dir of (env.PATH || env.Path || '').split(path.delimiter).filter(Boolean)) {
    for (const ext of exts) {
      const full = path.join(dir, cmd + ext.toLowerCase());
      if (!fs.existsSync(full)) continue;
      if (ext.toLowerCase() === '.cmd') {
        try {
          const m = /"%dp0%\\([^"]+?\.js)"/i.exec(fs.readFileSync(full, 'utf8'));
          const js = m && path.join(dir, m[1]);
          if (js && fs.existsSync(js)) return { cmd: process.execPath, argsPrefix: [js] };
        } catch { /* fall through to the shim path */ }
      }
      return { cmd: full, argsPrefix: [] };
    }
  }
  return { cmd, argsPrefix: [] };
}

module.exports = { buildArgs, startRun, detectUsageLimit, isStrictUsageLimit, resolveClaudeCommand };
