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

function acquireLock(lockFile, pid = process.pid, isAlive = defaultIsAlive) {
  fs.mkdirSync(path.dirname(lockFile), { recursive: true });
  // Second pass only happens after removing a stale lock.
  for (let attempt = 0; attempt < 2; attempt++) {
    try {
      const fd = fs.openSync(lockFile, 'wx');
      try {
        fs.writeSync(fd, String(pid));
      } finally {
        fs.closeSync(fd);
      }
      return true;
    } catch (err) {
      if (err.code !== 'EEXIST') throw err;
    }
    const holder = readPid(lockFile);
    if (holder !== null && isAlive(holder)) return false;
    try {
      fs.unlinkSync(lockFile);
    } catch (err) {
      if (err.code !== 'ENOENT') throw err;
    }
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

module.exports = { acquireLock, releaseLock, defaultIsAlive };
