'use strict';
const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { cleanupRunWorktrees, STALE_FOLDER_MIN } = require('../lib/worktrees');

const HOUR = 3600000;
const fwd = (p) => p.replace(/\\/g, '/');

function setup() {
  const base = fs.mkdtempSync(path.join(os.tmpdir(), 'wt-'));
  const runnerDir = path.join(base, 'ahms-runner');
  const runsDir = path.join(base, 'ahms-runs');
  fs.mkdirSync(runnerDir);
  fs.mkdirSync(runsDir);
  return { base, runnerDir, runsDir };
}

// A fake git: `worktrees` = [{ path, branch|null }], `dirty` = paths with changes, `fail` = [first arg words] to fail.
function fakeGit({ worktrees, dirty = [], fail = [], unpushed = [] }) {
  const calls = [];
  const git = (args) => {
    calls.push(args);
    const sub = args.slice(2);
    const key = sub.slice(0, 2).join(' ');
    if (fail.includes(key)) return { code: 1, stdout: '' };
    if (key === 'worktree list') {
      const text = worktrees.map((w) => `worktree ${w.path.replace(/\\/g, '/')}\nHEAD ${w.head || 'abc'}\n${w.branch ? `branch refs/heads/${w.branch}` : 'detached'}\n`).join('\n');
      return { code: 0, stdout: text };
    }
    if (key === 'branch -r') return { code: 0, stdout: unpushed.includes(sub[3]) ? '' : '  origin/dev\n' };
    if (sub[0] === 'status') return { code: 0, stdout: dirty.map(fwd).includes(fwd(args[1])) ? ' M file\n' : '' };
    return { code: 0, stdout: '' };
  };
  git.calls = calls;
  return git;
}
const ran = (git, ...words) => git.calls.filter((a) => words.every((w) => a.includes(w)));

function run(c, git, over = {}) {
  return cleanupRunWorktrees({
    runnerDir: c.runnerDir, runsDir: c.runsDir, latestOutcome: () => 'merged', heldIssues: [],
    now: () => new Date(), git, log: () => {}, ...over,
  });
}

test('merged and clean worktree is removed with its branch', () => {
  const c = setup();
  const wt = path.join(c.runsDir, 'AHMS-5');
  const git = fakeGit({ worktrees: [{ path: wt, branch: 'feature/AHMS-5-x' }] });
  run(c, git);
  assert.deepEqual(ran(git, 'worktree', 'remove'), [['-C', c.runnerDir, 'worktree', 'remove', fwd(wt)]]);
  assert.equal(ran(git, 'worktree', 'remove')[0].includes('--force'), false);
  assert.deepEqual(ran(git, 'branch', '-D'), [['-C', c.runnerDir, 'branch', '-D', 'feature/AHMS-5-x']]);
  assert.equal(ran(git, 'prune').length, 1);
  fs.rmSync(c.base, { recursive: true, force: true });
});

test('merged but dirty worktree is kept', () => {
  const c = setup();
  const wt = path.join(c.runsDir, 'AHMS-5');
  const git = fakeGit({ worktrees: [{ path: wt, branch: 'b' }], dirty: [wt] });
  run(c, git);
  assert.equal(ran(git, 'remove').length, 0);
  assert.equal(ran(git, 'branch', '-D').length, 0);
  fs.rmSync(c.base, { recursive: true, force: true });
});

test('not merged, no history, or non-issue folder name is kept', () => {
  const c = setup();
  const git = fakeGit({ worktrees: [
    { path: path.join(c.runsDir, 'AHMS-5'), branch: 'a' },
    { path: path.join(c.runsDir, 'AHMS-6'), branch: 'b' },
    { path: path.join(c.runsDir, 'scratch'), branch: 'c' },
  ] });
  run(c, git, { latestOutcome: (i) => (i === 'AHMS-5' ? 'failed' : null) });
  assert.equal(ran(git, 'remove').length, 0);
  fs.rmSync(c.base, { recursive: true, force: true });
});

test('worktree held by a slot is kept', () => {
  const c = setup();
  const git = fakeGit({ worktrees: [{ path: path.join(c.runsDir, 'AHMS-5'), branch: 'a' }] });
  run(c, git, { heldIssues: ['AHMS-5'] });
  assert.equal(ran(git, 'remove').length, 0);
  fs.rmSync(c.base, { recursive: true, force: true });
});

test('detached head worktree is removed without a branch delete', () => {
  const c = setup();
  const git = fakeGit({ worktrees: [{ path: path.join(c.runsDir, 'AHMS-38'), branch: null }] });
  run(c, git);
  assert.equal(ran(git, 'remove').length, 1);
  assert.equal(ran(git, 'branch', '-D').length, 0);
  fs.rmSync(c.base, { recursive: true, force: true });
});

test('branch checked out in another worktree is not deleted', () => {
  const c = setup();
  const git = fakeGit({ worktrees: [
    { path: path.join(c.runsDir, 'AHMS-5'), branch: 'feature/AHMS-5-s' },
    { path: path.join(c.base, 'other'), branch: 'feature/AHMS-5-s' },
  ] });
  run(c, git);
  assert.equal(ran(git, 'remove').length, 1);
  assert.equal(ran(git, 'branch', '-D').length, 0);
  fs.rmSync(c.base, { recursive: true, force: true });
});

test('worktrees outside runsDir are never touched', () => {
  const c = setup();
  const git = fakeGit({ worktrees: [
    { path: c.runnerDir, branch: 'runner-dev' },
    { path: path.join(c.base, 'AHMS-9'), branch: 'x' },
    { path: path.join(c.runsDir, '..', 'AHMS-7'), branch: 'y' },
    { path: c.runsDir, branch: 'z' },
  ] });
  run(c, git);
  assert.equal(ran(git, 'remove').length, 0);
  assert.equal(ran(git, 'status').length, 0);
  fs.rmSync(c.base, { recursive: true, force: true });
});

test('stale non-worktree folder removed, fresh kept, symlink skipped, registered worktree folder kept', () => {
  const c = setup();
  const old = path.join(c.runsDir, '_slot2_tmp');
  const fresh = path.join(c.runsDir, 'fresh');
  const reg = path.join(c.runsDir, 'AHMS-8');
  const outside = path.join(c.base, 'outside');
  for (const d of [old, fresh, reg, outside]) fs.mkdirSync(d);
  fs.writeFileSync(path.join(old, 's.js'), 'x');
  fs.writeFileSync(path.join(outside, 'keep.txt'), 'x');
  let linked = true;
  try { fs.symlinkSync(outside, path.join(c.runsDir, 'link'), 'junction'); } catch { linked = false; }
  const longAgo = new Date(Date.now() - 3 * HOUR);
  fs.utimesSync(path.join(old, 's.js'), longAgo, longAgo);
  fs.utimesSync(old, longAgo, longAgo);
  fs.utimesSync(reg, longAgo, longAgo);
  const git = fakeGit({ worktrees: [{ path: reg, branch: 'r' }] });
  run(c, git, { latestOutcome: () => 'failed' });
  assert.equal(fs.existsSync(old), false);
  assert.equal(fs.existsSync(fresh), true);
  assert.equal(fs.existsSync(reg), true);
  assert.equal(fs.existsSync(path.join(outside, 'keep.txt')), true);
  if (linked) assert.equal(fs.existsSync(path.join(c.runsDir, 'link')), true);
  assert.ok(STALE_FOLDER_MIN === 60);
  fs.rmSync(c.base, { recursive: true, force: true });
});

test('stale folder named like a held issue is kept', () => {
  const c = setup();
  const d = path.join(c.runsDir, 'AHMS-3');
  fs.mkdirSync(d);
  const longAgo = new Date(Date.now() - 3 * HOUR);
  fs.utimesSync(d, longAgo, longAgo);
  run(c, fakeGit({ worktrees: [] }), { heldIssues: ['AHMS-3'] });
  assert.equal(fs.existsSync(d), true);
  fs.rmSync(c.base, { recursive: true, force: true });
});

test('git errors never throw and a failed list removes nothing', () => {
  const c = setup();
  const d = path.join(c.runsDir, 'old');
  fs.mkdirSync(d);
  const longAgo = new Date(Date.now() - 3 * HOUR);
  fs.utimesSync(d, longAgo, longAgo);
  const logs = [];
  run(c, fakeGit({ worktrees: [], fail: ['worktree list'] }), { log: (m) => logs.push(m) });
  assert.equal(fs.existsSync(d), true);
  assert.ok(logs.length > 0);
  const wt = path.join(c.runsDir, 'AHMS-5');
  const thrower = () => { throw new Error('boom'); };
  assert.doesNotThrow(() => run(c, thrower));
  const git = fakeGit({ worktrees: [{ path: wt, branch: 'b' }], fail: ['worktree remove'] });
  assert.doesNotThrow(() => run(c, git));
  assert.equal(ran(git, 'branch', '-D').length, 0);
  fs.rmSync(c.base, { recursive: true, force: true });
});

test('worktree whose head is not on any remote is kept with its branch', () => {
  const c = setup();
  const git = fakeGit({ worktrees: [{ path: path.join(c.runsDir, 'AHMS-5'), branch: 'feature/AHMS-5-x', head: 'dead1' }], unpushed: ['dead1'] });
  run(c, git);
  assert.equal(ran(git, 'remove').length, 0);
  assert.equal(ran(git, 'branch', '-D').length, 0);
  assert.deepEqual(ran(git, 'branch', '-r')[0], ['-C', c.runnerDir, 'branch', '-r', '--contains', 'dead1']);
  fs.rmSync(c.base, { recursive: true, force: true });
});

test('branch not named for the issue, or main/dev, is kept but the worktree is removed', () => {
  for (const branch of ['dev', 'main', 'feature/AHMS-9-other', 'feature/AHMS-55-x', 'random']) {
    const c = setup();
    const git = fakeGit({ worktrees: [{ path: path.join(c.runsDir, 'AHMS-5'), branch }] });
    run(c, git);
    assert.equal(ran(git, 'remove').length, 1, branch);
    assert.equal(ran(git, 'branch', '-D').length, 0, branch);
    fs.rmSync(c.base, { recursive: true, force: true });
  }
  for (const branch of ['feature/ahms-5-x', 'fix/AHMS-5-y', 'chore/AHMS-5']) {
    const c = setup();
    const git = fakeGit({ worktrees: [{ path: path.join(c.runsDir, 'AHMS-5'), branch }] });
    run(c, git);
    assert.equal(ran(git, 'branch', '-D').length, 1, branch);
    fs.rmSync(c.base, { recursive: true, force: true });
  }
});

test('detached head on a remote ref is removed', () => {
  const c = setup();
  const git = fakeGit({ worktrees: [{ path: path.join(c.runsDir, 'AHMS-38'), branch: null, head: 'beef' }] });
  run(c, git);
  assert.equal(ran(git, 'remove').length, 1);
  fs.rmSync(c.base, { recursive: true, force: true });
});

test('old unregistered folder with a .git entry is kept', () => {
  const c = setup();
  for (const kind of ['file', 'dir']) {
    const d = path.join(c.runsDir, 'repo-' + kind);
    fs.mkdirSync(d);
    if (kind === 'file') fs.writeFileSync(path.join(d, '.git'), 'gitdir: x'); else fs.mkdirSync(path.join(d, '.git'));
    const longAgo = new Date(Date.now() - 3 * HOUR);
    for (const p of [path.join(d, '.git'), d]) fs.utimesSync(p, longAgo, longAgo);
  }
  run(c, fakeGit({ worktrees: [] }));
  assert.equal(fs.existsSync(path.join(c.runsDir, 'repo-file')), true);
  assert.equal(fs.existsSync(path.join(c.runsDir, 'repo-dir')), true);
  fs.rmSync(c.base, { recursive: true, force: true });
});

test('a registered worktree listed under a different spelling of the same real path is still registered', () => {
  const c = setup();
  const real = path.join(c.runsDir, 'AHMS-8');
  fs.mkdirSync(real);
  const longAgo = new Date(Date.now() - 3 * HOUR);
  fs.utimesSync(real, longAgo, longAgo);
  const alias = path.join(c.base, 'alias');
  let ok = true;
  try { fs.symlinkSync(c.runsDir, alias, 'junction'); } catch { ok = false; }
  if (!ok) return;
  run(c, fakeGit({ worktrees: [{ path: path.join(alias, 'AHMS-8'), branch: 'x' }] }), { latestOutcome: () => 'failed' });
  assert.equal(fs.existsSync(real), true);
  fs.rmSync(c.base, { recursive: true, force: true });
});
