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
};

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
    control: json('control'),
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

module.exports = { SETTING_MAX, readJson, writeJson, paths, loadSettings, getControl, setControl };
