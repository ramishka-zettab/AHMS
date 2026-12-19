'use strict';
// Reads the quality log: one JSON object per line, appended by the Claude run (see master-prompt.md).
const fs = require('node:fs');
const { paths } = require('./state');

const MAX_CHECK = 60;
const MAX_DETAIL = 240;
const READ_BYTES = 256 * 1024; // enough for the latest entries; never read a whole large file
const RESULTS = ['pass', 'fail', 'warn', 'info'];
const ISSUE_KEY = /^AHMS-\d+$/;

function clip(s, n) {
  const t = String(s === undefined || s === null ? '' : s).replace(/\s+/g, ' ').trim();
  return t.length > n ? t.slice(0, n) + '\u2026' : t;
}

function clean(o) {
  if (!o || typeof o !== 'object' || Array.isArray(o)) return null;
  const check = clip(o.check, MAX_CHECK);
  if (!check) return null;
  const at = typeof o.at === 'string' && !isNaN(Date.parse(o.at)) ? o.at : null;
  return {
    at,
    issue: typeof o.issue === 'string' && ISSUE_KEY.test(o.issue) ? o.issue : null,
    check,
    result: RESULTS.includes(o.result) ? o.result : 'info',
    detail: clip(o.detail, MAX_DETAIL),
  };
}

// Newest first, at most `limit` entries.
function readQuality(rootDir, limit) {
  let text = '';
  try {
    const file = paths(rootDir).quality;
    const size = fs.statSync(file).size;
    const fd = fs.openSync(file, 'r');
    try {
      const start = Math.max(0, size - READ_BYTES);
      const buf = Buffer.alloc(size - start);
      fs.readSync(fd, buf, 0, buf.length, start);
      text = buf.toString('utf8');
      if (start > 0) text = text.slice(text.indexOf('\n') + 1); // drop a cut first line
    } finally {
      fs.closeSync(fd);
    }
  } catch {
    return [];
  }
  const out = [];
  for (const line of text.split(/\r?\n/)) {
    if (!line) continue;
    let v;
    try {
      v = JSON.parse(line);
    } catch {
      continue; // half-written line
    }
    const e = clean(v);
    if (e) out.push(e);
  }
  return out.slice(-limit).reverse();
}

module.exports = { readQuality };
