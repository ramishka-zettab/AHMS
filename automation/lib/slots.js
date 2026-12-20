'use strict';
const { slotPaths, readJson } = require('./state');

// In-memory coordination between the parallel slots of one runner process.
function createCoordinator({ rootDir, now }) {
  const running = new Map();
  let picking = null; // { slot, startedAt }
  let pendingJiraHolder = null;

  function issueOf(slot) {
    const p = slotPaths(rootDir, slot);
    const progress = readJson(p.progress, null);
    if (progress && progress.issue) return progress.issue;
    const last = readJson(p.lastResult, null);
    return last && last.issue ? last.issue : null;
  }

  const coord = {
    orphanIssues: [],

    tryBeginPick(slot, pickTimeoutMs) {
      if (picking && picking.slot !== slot && now().getTime() - picking.startedAt < pickTimeoutMs) return false;
      picking = { slot, startedAt: now().getTime() };
      return true;
    },
    endPick(slot) {
      if (picking && picking.slot === slot) picking = null;
    },
    isPicking(slot) {
      return !!picking && picking.slot === slot;
    },

    setRunning(slot, isRunning) {
      if (isRunning) running.set(slot, now().getTime());
      else running.delete(slot);
    },
    // Who else holds `issue`: a slot number, 'orphan' (a run left by a crashed runner) or null.
    holderOf(issue, exceptSlot) {
      for (const slot of running.keys()) {
        if (slot !== exceptSlot && issueOf(slot) === issue) return slot;
      }
      return coord.orphanIssues.includes(issue) ? 'orphan' : null;
    },
    // Two slots on one issue: the one that started later stops (the higher slot number on a tie).
    // `holder` is the other slot's number, or 'orphan' for a run left by a crashed runner, which is older.
    mustYield(slot, holder) {
      if (!running.has(holder)) return true;
      const mine = running.get(slot);
      const theirs = running.get(holder);
      return mine > theirs || (mine === theirs && slot > holder);
    },
    runningCount() {
      return running.size;
    },
    anyRunning() {
      return running.size > 0;
    },

    takenIssues(exceptSlot) {
      const taken = new Set();
      for (const slot of running.keys()) {
        if (slot === exceptSlot) continue;
        const issue = issueOf(slot);
        if (issue) taken.add(issue);
      }
      for (const issue of coord.orphanIssues) taken.add(issue);
      return [...taken];
    },

    claimPendingJira(slot) {
      if (pendingJiraHolder !== null && pendingJiraHolder !== slot) return false;
      pendingJiraHolder = slot;
      return true;
    },
    releasePendingJira(slot) {
      if (pendingJiraHolder === slot) pendingJiraHolder = null;
    },

    globalState({ slotStatuses, control, usageResumeAt }) {
      const errored = slotStatuses.find((s) => s.state === 'error');
      const message = errored ? `slot ${errored.slot}: ${errored.message || ''}` : '';
      if (slotStatuses.some((s) => s.state === 'running')) return { state: 'running', message };
      if (usageResumeAt && new Date(usageResumeAt).getTime() > now().getTime()) return { state: 'waiting-usage', message };
      if (control === 'pause') return { state: 'paused', message };
      if (control === 'stop') return { state: 'stopped', message };
      if (errored) return { state: 'error', message };
      return { state: 'idle', message: '' };
    },
  };
  return coord;
}

module.exports = { createCoordinator };
