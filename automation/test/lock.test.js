'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { acquireLock, releaseLock, defaultIsAlive } = require('../lib/lock');

function lockPath(t) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'ahms-lock-'));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  return path.join(dir, 'state', 'runner.lock');
}

test('second acquire fails while first holder alive', (t) => {
  const f = lockPath(t);
  assert.equal(acquireLock(f, 111, () => true), true);
  assert.equal(acquireLock(f, 222, () => true), false);
  assert.equal(fs.readFileSync(f, 'utf8').trim(), '111');
});

test('stale lock from dead pid is taken over', (t) => {
  const f = lockPath(t);
  assert.equal(acquireLock(f, 111, () => true), true);
  assert.equal(acquireLock(f, 222, () => false), true);
  assert.equal(fs.readFileSync(f, 'utf8').trim(), '222');
});

test('lock with garbage content counts as stale', (t) => {
  const f = lockPath(t);
  fs.mkdirSync(path.dirname(f), { recursive: true });
  fs.writeFileSync(f, 'not-a-pid');
  assert.equal(acquireLock(f, 222, () => true), true);
  assert.equal(fs.readFileSync(f, 'utf8').trim(), '222');
});

test('release by another pid leaves lock', (t) => {
  const f = lockPath(t);
  acquireLock(f, 111, () => true);
  releaseLock(f, 222);
  assert.ok(fs.existsSync(f));
  releaseLock(f, 111);
  assert.equal(fs.existsSync(f), false);
});

test('release with no lock file does not throw', (t) => {
  releaseLock(lockPath(t), 111);
});

test('defaultIsAlive is true for the current process', () => {
  assert.equal(defaultIsAlive(process.pid), true);
});

test('takeover does not steal a lock acquired by a rival mid-takeover', (t) => {
  const f = lockPath(t);
  acquireLock(f, 111, () => true);
  let rivalRan = false;
  const isAlive = (pid) => {
    if (pid === 111 && !rivalRan) {
      rivalRan = true;
      assert.equal(acquireLock(f, 333, () => false), true); // rival takes over first
      return false; // we still saw 111 as dead
    }
    return pid === 333;
  };
  assert.equal(acquireLock(f, 222, isAlive), false);
  assert.equal(fs.readFileSync(f, 'utf8').trim(), '333');
  assert.deepEqual(fs.readdirSync(path.dirname(f)), ['runner.lock']);
});

test('no empty lock file is ever visible after acquire', (t) => {
  const f = lockPath(t);
  acquireLock(f, 111, () => true);
  assert.equal(fs.readFileSync(f, 'utf8'), '111');
  assert.deepEqual(fs.readdirSync(path.dirname(f)), ['runner.lock']);
});
