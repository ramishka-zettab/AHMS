'use strict';
const fs = require('node:fs');
const { readJson, writeJson, paths } = require('./state');

const COUNTED = ['failed', 'timeout'];
const RESET = 'reset';

function appendRun(rootDir, run) {
  const p = paths(rootDir);
  fs.mkdirSync(p.stateDir, { recursive: true });
  fs.appendFileSync(p.history, JSON.stringify(run) + '\n');
}

function readAll(rootDir) {
  let text;
  try {
    text = fs.readFileSync(paths(rootDir).history, 'utf8');
  } catch {
    return [];
  }
  const runs = [];
  for (const line of text.split('\n')) {
    if (!line.trim()) continue;
    try {
      runs.push(JSON.parse(line));
    } catch {
      // half-written line (e.g. power cut): ignore
    }
  }
  return runs;
}

// Runs only: reset markers (see markReset) are not runs.
function readHistory(rootDir) {
  return readAll(rootDir).filter((r) => r.outcome !== RESET);
}

// Retry and Answer call this: the failure streak for the issue starts again from zero.
function markReset(rootDir, issue, now = new Date()) {
  appendRun(rootDir, { issue, outcome: RESET, at: now.toISOString() });
}

function runsOn(rootDir, date) {
  const same = (d) =>
    d.getFullYear() === date.getFullYear() &&
    d.getMonth() === date.getMonth() &&
    d.getDate() === date.getDate();
  return readHistory(rootDir).filter((r) => same(new Date(r.startedAt))).length;
}

function failuresInRow(rootDir, issue) {
  const runs = readAll(rootDir).filter((r) => r.issue === issue);
  let count = 0;
  for (let i = runs.length - 1; i >= 0; i--) {
    const o = runs[i].outcome;
    if (o === 'merged' || o === RESET) break;
    if (COUNTED.includes(o)) count++;
  }
  return count;
}

// Outcome of the newest run row for the issue, or null (reset markers are not runs).
function latestOutcome(rootDir, issue) {
  const runs = readHistory(rootDir).filter((r) => r.issue === issue);
  return runs.length ? runs[runs.length - 1].outcome : null;
}

function getSkip(rootDir) {
  const v = readJson(paths(rootDir).skip, []);
  return Array.isArray(v) ? v : [];
}

function addSkip(rootDir, issue) {
  const list = getSkip(rootDir);
  if (!list.includes(issue)) writeJson(paths(rootDir).skip, [...list, issue]);
}

function removeSkip(rootDir, issue) {
  writeJson(paths(rootDir).skip, getSkip(rootDir).filter((i) => i !== issue));
}

function getPendingJira(rootDir) {
  const v = readJson(paths(rootDir).pendingJira, {}) || {};
  return {
    block: Array.isArray(v.block) ? v.block : [],
    unblock: Array.isArray(v.unblock) ? v.unblock : [],
  };
}

function queueJira(rootDir, kind, issue) {
  if (kind !== 'block' && kind !== 'unblock') {
    throw new Error(`invalid jira change kind: ${kind}`);
  }
  const other = kind === 'block' ? 'unblock' : 'block';
  const pending = getPendingJira(rootDir);
  pending[other] = pending[other].filter((i) => i !== issue);
  if (!pending[kind].includes(issue)) pending[kind].push(issue);
  writeJson(paths(rootDir).pendingJira, pending);
}

function clearPendingJira(rootDir) {
  writeJson(paths(rootDir).pendingJira, { block: [], unblock: [] });
}

function removePendingJira(rootDir, sent) {
  const pending = getPendingJira(rootDir);
  const gone = (kind) => (Array.isArray(sent && sent[kind]) ? sent[kind] : []);
  writeJson(paths(rootDir).pendingJira, {
    block: pending.block.filter((i) => !gone('block').includes(i)),
    unblock: pending.unblock.filter((i) => !gone('unblock').includes(i)),
  });
}

module.exports = {
  appendRun,
  readHistory,
  markReset,
  runsOn,
  failuresInRow,
  latestOutcome,
  getSkip,
  addSkip,
  removeSkip,
  getPendingJira,
  queueJira,
  clearPendingJira,
  removePendingJira,
};
