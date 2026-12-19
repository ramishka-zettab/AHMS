'use strict';
const fs = require('node:fs');
const path = require('node:path');

// Per-key maximums (minutes or counts) for the numeric settings; one map for the API, the page and the loop.
const SETTING_MAX = {
  runTimeoutMin: 1440,
  maxRunsPerDay: 500,
  maxFailuresInRow: 20,
  usageWaitMin: 1440,
  sleepAfterRunMin: 1440,
  sleepNoIssueMin: 1440,
  parallelRuns: 3,
  pickTimeoutMin: 60,
};

const MAX_SLOTS = 3;

const CONTROL_VALUES = ['run', 'pause', 'stop'];

function readJson(file, fallback) {
  try {
    return JSON.parse(fs.readFileSync(file, 'utf8'));
  } catch {
    return fallback;
  }
}

function writeJson(file, value) {
  fs.mkdirSync(path.dirname(file), { recursive: true });
  const tmp = file + '.tmp';
  fs.writeFileSync(tmp, JSON.stringify(value, null, 2));
  fs.renameSync(tmp, file);
}

function paths(rootDir) {
  const stateDir = path.join(rootDir, 'state');
  const json = (name) => path.join(stateDir, name + '.json');
  return {
    stateDir,
    logsDir: path.join(stateDir, 'logs'),
    slotsDir: path.join(stateDir, 'slots'),
    usageWait: json('usage-wait'),
    control: json('control'),
    wake: json('wake'),
    status: json('status'),
    progress: json('progress'),
    lastResult: json('last-result'),
    quality: path.join(stateDir, 'quality-log.jsonl'),
    settings: json('settings'),
    skip: json('skip'),
    owned: json('owned'),
    pendingJira: json('pending-jira'),
    lock: path.join(stateDir, 'runner.lock'),
    history: path.join(stateDir, 'history.jsonl'),
    needsHuman: path.join(rootDir, 'needs-human.md'),
  };
}

function slotPaths(rootDir, slot) {
  const dir = path.join(paths(rootDir).slotsDir, String(slot));
  return {
    dir,
    status: path.join(dir, 'status.json'),
    progress: path.join(dir, 'progress.json'),
    lastResult: path.join(dir, 'last-result.json'),
  };
}

// One-time move of the old single-runner files into slot 1. Returns true if it moved anything.
function migrateSingleSlot(rootDir) {
  const p = paths(rootDir);
  const s1 = slotPaths(rootDir, 1);
  if (fs.existsSync(s1.dir)) return false;
  const pairs = [[p.status, s1.status], [p.progress, s1.progress], [p.lastResult, s1.lastResult]];
  const present = pairs.filter(([from]) => fs.existsSync(from));
  if (present.length === 0) return false;
  fs.mkdirSync(s1.dir, { recursive: true });
  for (const [from, to] of present) fs.renameSync(from, to);
  return true;
}

function loadSettings(rootDir) {
  const defaults = readJson(path.join(rootDir, 'config.example.json'), {});
  const overrides = readJson(paths(rootDir).settings, {});
  return { ...defaults, ...overrides };
}

function getControl(rootDir) {
  const cmd = (readJson(paths(rootDir).control, {}) || {}).cmd;
  return CONTROL_VALUES.includes(cmd) ? cmd : 'stop';
}

function setControl(rootDir, cmd) {
  if (!CONTROL_VALUES.includes(cmd)) {
    throw new Error(`invalid control command: ${cmd}`);
  }
  writeJson(paths(rootDir).control, { cmd });
}

// Wake signal: a counter the dashboard bumps (Start/Resume, an answer, Retry) so every sleeping slot
// looks again at once. It only shortens a sleep; the loop still checks control, usage wait and limits.
function getWake(rootDir) {
  const n = (readJson(paths(rootDir).wake, {}) || {}).n;
  return Number.isInteger(n) ? n : 0;
}

function bumpWake(rootDir) {
  writeJson(paths(rootDir).wake, { n: getWake(rootDir) + 1 });
}

module.exports = { getWake, bumpWake, SETTING_MAX, MAX_SLOTS, slotPaths, migrateSingleSlot, readJson, writeJson, paths, loadSettings, getControl, setControl };
