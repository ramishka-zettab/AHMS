'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { buildArgs, startRun, detectUsageLimit, isStrictUsageLimit, resolveClaudeCommand } = require('../lib/claude-run');

const FAKE = path.join(__dirname, 'fake-claude.js');

function tmpDir(t) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'claude-run-'));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  return dir;
}

function alive(pid) {
  try { process.kill(pid, 0); return true; } catch { return false; }
}

function run(dir, mode, extra = {}) {
  return startRun({
    cmd: process.execPath,
    args: [FAKE],
    cwd: dir,
    logFile: path.join(dir, 'logs', 'run.log'),
    timeoutMs: 30000,
    env: { ...process.env, FAKE_MODE: mode, RUNNER_STATE_DIR: path.join(dir, 'state') },
    ...extra,
  });
}

test('buildArgs includes model and allowlist and never skip-permissions', () => {
  const args = buildArgs({ model: 'm1' }, 'do it', ['Read', 'Bash(git:*)']);
  assert.deepEqual(args, ['-p', 'do it', '--model', 'm1', '--allowedTools', 'Read', 'Bash(git:*)',
    '--output-format', 'stream-json', '--verbose']);
  assert.ok(!args.includes('--dangerously-skip-permissions'));
});

test('timeout kills hang run', async (t) => {
  const dir = tmpDir(t);
  const r = run(dir, 'hang', { timeoutMs: 500 });
  const exit = await r.done;
  assert.equal(exit.timedOut, true);
  assert.equal(exit.killed, true);
  assert.equal(alive(r.pid), false);
});

test('kill() stops hang run', async (t) => {
  const dir = tmpDir(t);
  const r = run(dir, 'hang');
  setTimeout(() => r.kill(), 300);
  const exit = await r.done;
  assert.equal(exit.killed, true);
  assert.equal(exit.timedOut, false);
  assert.equal(alive(r.pid), false);
});

test('usage-limit output detected', async (t) => {
  const dir = tmpDir(t);
  const now = new Date(); now.setHours(1, 0, 0, 0);
  const exit = await run(dir, 'usage-limit', { now }).done;
  assert.notEqual(exit.exitCode, 0);
  assert.equal(exit.usageLimitResetAt.getHours(), 3);
  assert.equal(exit.usageLimitResetAt.getMinutes(), 0);
});

test('detectUsageLimit: next occurrence, sentinel, ISO, no match', () => {
  const text = 'Claude usage limit reached. Your limit resets at 03:00';
  const early = new Date(2026, 5, 10, 1, 0);
  const late = new Date(2026, 5, 10, 5, 0);
  assert.deepEqual(detectUsageLimit(text, early), new Date(2026, 5, 10, 3, 0));
  assert.deepEqual(detectUsageLimit(text, late), new Date(2026, 5, 11, 3, 0));
  assert.equal(detectUsageLimit('rate limit hit', early).getTime(), 0);
  assert.equal(detectUsageLimit('usage limit, resets 2026-06-10T09:30:00Z', early).toISOString(), '2026-06-10T09:30:00.000Z');
  assert.equal(detectUsageLimit('all good', early), null);
});

test('isStrictUsageLimit: only the plan-limit wording or a 429, not "rate limit" prose (AHMS-237)', () => {
  const err = (extra) => `{"type":"result","is_error":true,${extra}}`;
  assert.equal(isStrictUsageLimit(err('"result":"You\'ve hit your 5-hour limit \u00b7 resets 6pm"')), true);
  assert.equal(isStrictUsageLimit(err('"api_error_status":429,"result":"x"')), true);
  const ok = (text) => `{"type":"result","is_error":false,"api_error_status":null,"result":"${text}"}`;
  assert.equal(isStrictUsageLimit(ok('If users hit your rate limit retry')), false);
  assert.equal(isStrictUsageLimit(ok('you may hit your daily limit soon')), false);
  // the strict text must be on the same line as is_error:true
  assert.equal(isStrictUsageLimit('{"is_error":true,"result":"boom"}\nyou may hit your daily limit soon'), false);
  // trimmed copy of a real run's last lines (ids blanked)
  const sample = fs.readFileSync(path.join(__dirname, 'fixtures', 'usage-limit-result.jsonl'), 'utf8');
  assert.equal(isStrictUsageLimit(sample), true);
  assert.equal(isStrictUsageLimit('Added rate limit to the login endpoint'), false);
  assert.equal(isStrictUsageLimit('Claude usage limit reached'), false);
});

test('log file receives output', async (t) => {
  const dir = tmpDir(t);
  const exit = await run(dir, 'usage-limit').done;
  assert.ok(exit);
  const log = fs.readFileSync(path.join(dir, 'logs', 'run.log'), 'utf8');
  assert.match(log, /usage limit reached/);
});

test('fake merged mode writes last-result and exits 0; crash exits 1', async (t) => {
  const dir = tmpDir(t);
  const ok = await run(dir, 'merged').done;
  assert.equal(ok.exitCode, 0);
  const res = JSON.parse(fs.readFileSync(path.join(dir, 'state', 'last-result.json'), 'utf8'));
  assert.deepEqual(res, { issue: 'AHMS-1', outcome: 'merged' });
  const bad = await run(dir, 'crash').done;
  assert.equal(bad.exitCode, 1);
  assert.equal(JSON.parse(fs.readFileSync(path.join(dir, 'state', 'progress.json'), 'utf8')).issue, 'AHMS-1');
});

test('resolveClaudeCommand returns a cmd/argsPrefix shape', () => {
  const r = resolveClaudeCommand('definitely-not-a-real-cmd-xyz');
  assert.equal(r.cmd, 'definitely-not-a-real-cmd-xyz');
  assert.deepEqual(r.argsPrefix, []);
});

test('detectUsageLimit understands am/pm reset times', () => {
  const now = new Date(2026, 5, 10, 10, 0);
  const at = (text) => detectUsageLimit(`usage limit reached, ${text}`, now);
  assert.deepEqual(at('resets 3:30pm'), new Date(2026, 5, 10, 15, 30));
  assert.deepEqual(at('resets at 3pm'), new Date(2026, 5, 10, 15, 0));
  assert.deepEqual(at('resets at 3:30 PM'), new Date(2026, 5, 10, 15, 30));
  assert.deepEqual(at('resets 12am'), new Date(2026, 5, 11, 0, 0));
  assert.deepEqual(at('resets 12:15 pm'), new Date(2026, 5, 10, 12, 15));
  assert.equal(at('resets 13pm').getTime(), 0);
  assert.equal(at('resets in 5 minutes').getTime(), 0);
});

test('a log write failure does not crash the run', async (t) => {
  const dir = tmpDir(t);
  const logFile = path.join(dir, 'logs', 'is-a-dir');
  fs.mkdirSync(logFile, { recursive: true });
  const h = run(dir, 'usage-limit', { logFile });
  const res = await h.done;
  assert.equal(res.exitCode, 2);
  assert.match(res.logError, /EISDIR|EPERM|EACCES/);
});

test('buildArgs adds --add-dir for extra work folders, before the output flags', () => {
  const args = buildArgs({ model: 'm1' }, 'do it', ['Read'], ['C:/x/ahms-runs']);
  assert.deepEqual(args, ['-p', 'do it', '--model', 'm1', '--allowedTools', 'Read',
    '--add-dir', 'C:/x/ahms-runs', '--output-format', 'stream-json', '--verbose']);
});

test('detectUsageLimit only looks at the last 4 KB (the CLI final error, not earlier text)', () => {
  const now = new Date(2026, 5, 10, 12, 0);
  const early = 'the issue talks about a rate limit\n' + 'o'.repeat(5000);
  assert.equal(detectUsageLimit(early, now), null);
  const late = 'o'.repeat(5000) + '\nClaude usage limit reached';
  assert.ok(detectUsageLimit(late, now) instanceof Date);
});

test('buildArgs adds --settings (the hook settings) before the output flags (AHMS-231)', () => {
  const args = buildArgs({ model: 'm1' }, 'do it', ['Read'], ['C:/x/runs'], [], '{"hooks":{}}');
  assert.deepEqual(args, ['-p', 'do it', '--model', 'm1', '--allowedTools', 'Read',
    '--add-dir', 'C:/x/runs', '--settings', '{"hooks":{}}', '--output-format', 'stream-json', '--verbose']);
});

test('buildArgs adds --disallowedTools before --add-dir and the output flags', () => {
  const args = buildArgs({ model: 'm1' }, 'do it', ['Read'], ['C:/x/runs'], ['Bash(gh api:*)']);
  assert.deepEqual(args, ['-p', 'do it', '--model', 'm1', '--allowedTools', 'Read',
    '--disallowedTools', 'Bash(gh api:*)', '--add-dir', 'C:/x/runs', '--output-format', 'stream-json', '--verbose']);
});

test('detectUsageLimit understands the plan-limit message (AHMS-237)', () => {
  const now = new Date(2026, 5, 10, 10, 0);
  const real = 'You\'ve hit your 5-hour limit \u00b7 resets 6pm (Asia/Colombo)';
  assert.deepEqual(detectUsageLimit(real, now), new Date(2026, 5, 10, 18, 0));
  assert.deepEqual(detectUsageLimit(real, new Date(2026, 5, 10, 19, 0)), new Date(2026, 5, 11, 18, 0));
  assert.ok(detectUsageLimit("You've hit your weekly limit \u00b7 resets 9am (Asia/Colombo)", now) instanceof Date);
  assert.ok(detectUsageLimit("You've hit your Opus limit", now).getTime() === 0);
  // a stream-json result with a 429 counts even without the wording
  const json = '{"type":"result","is_error":true,"api_error_status":429,"result":"slow down"}';
  assert.equal(detectUsageLimit(json, now).getTime(), 0);
  // ordinary text about limits does not
  assert.equal(detectUsageLimit('I raised the limit of the loop; users hit the page limit rarely', now), null);
  assert.equal(detectUsageLimit('{"api_error_status":null,"result":"done"}', now), null);
});
