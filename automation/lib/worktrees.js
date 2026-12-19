'use strict';
const fs = require('node:fs');
const path = require('node:path');
const { spawnSync } = require('node:child_process');

const RUNS_DIR_NAME = 'ahms-runs'; // sibling of the runner folder; matches master-prompt.md
const STALE_FOLDER_MIN = 60; // a non-worktree folder younger than this may still be in use by a run
const GIT_TIMEOUT_MS = 60000;
const ISSUE_KEY = /^[A-Z][A-Z0-9]+-\d+$/i;

const runsDirFor = (runnerDir) => path.join(path.dirname(runnerDir), RUNS_DIR_NAME);

// git with an args array (never a shell string); returns { code, stdout }.
function defaultGit(args) {
  const r = spawnSync('git', args, { encoding: 'utf8', timeout: GIT_TIMEOUT_MS, windowsHide: true });
  return { code: r.status === null ? -1 : r.status, stdout: r.stdout || '' };
}

// Compare form of a path: absolute, forward slashes, case-insensitive on Windows.
function norm(p) {
  const s = path.resolve(p).replace(/\\/g, '/').replace(/\/+$/, '');
  return process.platform === 'win32' ? s.toLowerCase() : s;
}

function isInside(dir, p) {
  const d = norm(dir);
  const n = norm(p);
  return n !== d && n.startsWith(`${d}/`);
}

function parseWorktrees(text) {
  const list = [];
  let cur = null;
  for (const raw of text.split('\n')) {
    const line = raw.replace(/\r$/, '');
    if (line.startsWith('worktree ')) {
      cur = { path: line.slice('worktree '.length), branch: null };
      list.push(cur);
    } else if (cur && line.startsWith('branch ')) {
      cur.branch = line.slice('branch '.length).replace(/^refs\/heads\//, '');
    }
  }
  return list;
}

function newestMtimeMs(dir) {
  let newest = fs.lstatSync(dir).mtimeMs;
  for (const name of fs.readdirSync(dir)) {
    try { newest = Math.max(newest, fs.lstatSync(path.join(dir, name)).mtimeMs); } catch { /* vanished */ }
  }
  return newest;
}

// Removes the worktrees of merged runs and stale leftover folders under runsDir. Never throws.
function cleanupRunWorktrees({ runnerDir, runsDir, latestOutcome, heldIssues = [], now = () => new Date(), git = defaultGit, log = () => {} }) {
  const summary = { removed: [], skipped: [] };
  const skip = (what, why) => { summary.skipped.push(`${what}: ${why}`); log(`worktree cleanup: kept ${what} (${why})`); };
  try {
    const held = new Set(heldIssues);
    const listed = git(['-C', runnerDir, 'worktree', 'list', '--porcelain']);
    if (listed.code !== 0) { log('worktree cleanup: git worktree list failed; nothing removed'); return summary; }
    const worktrees = parseWorktrees(listed.stdout);
    const registered = new Set(worktrees.map((w) => norm(w.path)));

    for (const wt of worktrees) {
      if (!isInside(runsDir, wt.path)) continue; // the runner folder, the user's checkout, anything else
      const name = path.basename(wt.path);
      try {
        if (!ISSUE_KEY.test(name)) { skip(wt.path, 'folder name is not an issue key'); continue; }
        if (held.has(name)) { skip(wt.path, 'issue is held by a slot'); continue; }
        if (latestOutcome(name) !== 'merged') { skip(wt.path, 'latest run is not merged'); continue; }
        const st = git(['-C', wt.path, 'status', '--porcelain']);
        if (st.code !== 0) { skip(wt.path, 'git status failed'); continue; }
        if (st.stdout.trim() !== '') { skip(wt.path, 'has uncommitted changes'); continue; }
        const rm = git(['-C', runnerDir, 'worktree', 'remove', wt.path]);
        if (rm.code !== 0) { skip(wt.path, 'git worktree remove failed'); continue; }
        summary.removed.push(wt.path);
        log(`worktree cleanup: removed ${wt.path}`);
        if (wt.branch) {
          if (worktrees.some((o) => o !== wt && o.branch === wt.branch)) { skip(`branch ${wt.branch}`, 'checked out elsewhere'); continue; }
          const br = git(['-C', runnerDir, 'branch', '-D', wt.branch]);
          if (br.code !== 0) skip(`branch ${wt.branch}`, 'git branch -D failed');
          else log(`worktree cleanup: deleted branch ${wt.branch}`);
        }
      } catch (err) {
        skip(wt.path, `error: ${err.message}`);
      }
    }

    let entries = [];
    try { entries = fs.readdirSync(runsDir); } catch { /* no runs folder yet */ }
    const cutoff = now().getTime() - STALE_FOLDER_MIN * 60000;
    for (const name of entries) {
      const dir = path.join(runsDir, name);
      try {
        if (registered.has(norm(dir))) continue;
        const lst = fs.lstatSync(dir);
        if (lst.isSymbolicLink()) { skip(dir, 'is a link'); continue; }
        if (!lst.isDirectory()) continue;
        if (held.has(name)) { skip(dir, 'issue is held by a slot'); continue; }
        if (newestMtimeMs(dir) > cutoff) { skip(dir, `changed in the last ${STALE_FOLDER_MIN} minutes`); continue; }
        fs.rmSync(dir, { recursive: true, force: true });
        summary.removed.push(dir);
        log(`worktree cleanup: removed stale folder ${dir}`);
      } catch (err) {
        skip(dir, `error: ${err.message}`);
      }
    }

    git(['-C', runnerDir, 'worktree', 'prune']);
  } catch (err) {
    log(`worktree cleanup failed: ${err.message}`);
  }
  return summary;
}

module.exports = { cleanupRunWorktrees, runsDirFor, RUNS_DIR_NAME, STALE_FOLDER_MIN, parseWorktrees };
