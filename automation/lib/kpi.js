'use strict';
// KPI maths for the dashboard. Pure: takes what the server already reads (history, quality log,
// questions, skip list) and the clock, returns plain numbers. No file access here.
const HOUR_MS = 3600000;
const WEEK_MS = 7 * 24 * HOUR_MS;
const FAILED = ['failed', 'timeout'];
const REVIEW_ROUND = /^review round (\d+)/i;

const ms = (iso) => {
  const t = Date.parse(iso);
  return Number.isNaN(t) ? null : t;
};
const mean = (list) => (list.length ? list.reduce((a, b) => a + b, 0) / list.length : null);

// Rounds of one merged run: the highest "Review round n" logged for its issue while the run lasted.
// null when the quality log has no review entry for it (rounds are then unknown, not zero).
function roundsOf(run, start, end, quality) {
  let best = null;
  for (const q of quality) {
    if (q.issue !== run.issue) continue;
    const m = REVIEW_ROUND.exec(String(q.check || ''));
    const t = ms(q.at);
    if (!m || t === null || t < start || t > end) continue;
    best = Math.max(best === null ? 0 : best, Number(m[1]));
  }
  return best;
}

function windowKpi(from, now, runs, quality, slots, running) {
  const inWin = runs.filter((r) => r.start >= from && r.start <= now);
  const merged = inWin.filter((r) => r.run.outcome === 'merged');
  const rounds = merged.map((r) => roundsOf(r.run, r.start, r.end, quality)).filter((n) => n !== null);
  // Slot use: run time inside the window (finished runs and runs still going) over slots x elapsed time.
  let busy = 0;
  for (const r of runs) busy += Math.max(0, Math.min(r.end, now) - Math.max(r.start, from));
  for (const s of running) busy += Math.max(0, now - Math.max(s, from));
  const capacity = slots * (now - from);
  return {
    runs: inWin.length,
    merged: merged.length,
    failed: inWin.filter((r) => FAILED.includes(r.run.outcome)).length,
    avgMergeMs: mean(merged.map((r) => r.end - r.start)),
    reviewRounds: mean(rounds),
    slotUsePct: capacity > 0 ? Math.min(100, Math.round((busy / capacity) * 100)) : 0,
  };
}

function computeKpi({ history, quality, questions, skip, slots, running, now }) {
  const t = now.getTime();
  const runs = [];
  for (const run of history) {
    const start = ms(run.startedAt);
    const end = ms(run.endedAt);
    if (start !== null && end !== null) runs.push({ run, start, end });
  }
  const startsOfRunning = (running || []).map((r) => ms(r.startedAt)).filter((x) => x !== null);
  const dayStart = new Date(now.getFullYear(), now.getMonth(), now.getDate()).getTime();
  const open = (questions || []).filter((q) => q.answer === null);
  const blocked = new Set([...(skip || []), ...open.map((q) => q.issue)]);
  return {
    today: windowKpi(dayStart, t, runs, quality || [], slots, startsOfRunning),
    week: windowKpi(t - WEEK_MS, t, runs, quality || [], slots, startsOfRunning),
    openQuestions: open.length,
    blocked: blocked.size,
  };
}

module.exports = { computeKpi };
