'use strict';
const fs = require('node:fs');
const path = require('node:path');

function defaultIsAlive(pid) {
  try {
    process.kill(pid, 0);
    return true;
  } catch (err) {
    return err.code === 'EPERM'; // exists but not signalable
  }
}

function readPid(lockFile) {
  try {
    const pid = Number.parseInt(fs.readFileSync(lockFile, 'utf8').trim(), 10);
    return Number.isInteger(pid) && pid > 0 ? pid : null;
  } catch {
    return null;
  }
}

// Create the lock atomically with its content: write the pid to a unique temp
// file, then hard-link it into place (fails with EEXIST if a lock exists).
function tryCreate(lockFile, pid) {
  const tmp = `${lockFile}.tmp.${pid}.${process.pid}.${Date.now()}`;
  fs.writeFileSync(tmp, String(pid), { flag: 'wx' });
  try {
    fs.linkSync(tmp, lockFile);
    return true;
  } catch (err) {
    if (err.code === 'EEXIST') return false;
    throw err;
  } finally {
    fs.rmSync(tmp, { force: true });
  }
}

function acquireLock(lockFile, pid = process.pid, isAlive = defaultIsAlive) {
  fs.mkdirSync(path.dirname(lockFile), { recursive: true });
  // Second pass only happens after removing a stale lock.
  for (let attempt = 0; attempt < 2; attempt++) {
    if (tryCreate(lockFile, pid)) return true;
    const holder = readPid(lockFile);
    if (holder !== null && isAlive(holder)) return false;
    // Take over by renaming (atomic) rather than unlinking, so we never delete
    // a fresh lock a rival created after our stale check.
    const stale = `${lockFile}.stale.${pid}.${process.pid}.${Date.now()}`;
    try {
      fs.renameSync(lockFile, stale);
    } catch (err) {
      if (err.code === 'ENOENT') continue; // someone removed it; retry create
      throw err;
    }
    const moved = readPid(stale);
    if (moved !== holder && moved !== null && isAlive(moved)) {
      // We grabbed a live lock created by a rival; put it back.
      try {
        fs.linkSync(stale, lockFile);
      } catch (err) {
        if (err.code !== 'EEXIST') throw err;
      }
      fs.rmSync(stale, { force: true });
      return false;
    }
    fs.rmSync(stale, { force: true });
  }
  return false;
}

function releaseLock(lockFile, pid = process.pid) {
  if (readPid(lockFile) !== pid) return;
  try {
    fs.unlinkSync(lockFile);
  } catch (err) {
    if (err.code !== 'ENOENT') throw err;
  }
}

module.exports = { acquireLock, releaseLock, defaultIsAlive, readPid };
