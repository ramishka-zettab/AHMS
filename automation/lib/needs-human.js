'use strict';
const fs = require('node:fs');
const { paths } = require('./state');
const { removeSkip, queueJira, markReset } = require('./history');

const HEADING = /^## (AHMS-\d+) \u00b7 (\d{4}-\d{2}-\d{2})\s*$/;
const ANSWER = /^Answer: ?(.*)$/;

function readEntries(file) {
  let text;
  try {
    text = fs.readFileSync(file, 'utf8');
  } catch {
    return null;
  }
  const lines = text.split(/\r?\n/);
  const entries = [];
  let cur = null;
  lines.forEach((line, index) => {
    const m = HEADING.exec(line);
    if (m) {
      cur = { issue: m[1], date: m[2], start: index, qLines: [], answer: null };
      entries.push(cur);
    } else if (/^## /.test(line)) {
      cur = null; // other heading: ends the entry, ignored
    } else if (cur) {
      const a = cur.answer === null ? ANSWER.exec(line) : null;
      if (a) {
        const text = a[1].trim();
        if (text) cur.answer = text; // an empty Answer line is not an answer and not part of the question
      } else if (cur.answer === null) {
        cur.qLines.push(line);
      }
    }
  });
  return { lines, entries };
}

function listQuestions(rootDir) {
  const parsed = readEntries(paths(rootDir).needsHuman);
  if (!parsed) return [];
  return parsed.entries.map((e) => ({
    issue: e.issue,
    date: e.date,
    question: e.qLines.join('\n').trim(),
    answer: e.answer,
  }));
}

function answerQuestion(rootDir, issue, answer) {
  const file = paths(rootDir).needsHuman;
  const text = String(answer).replace(/[\r\n]+/g, ' ').trim();
  if (!text) throw new Error('answer is empty');
  const parsed = readEntries(file);
  if (!parsed) throw new Error('needs-human file not found');
  const open = parsed.entries.filter((e) => e.issue === issue && e.answer === null);
  if (!open.length) throw new Error(`no open question for ${issue}`);
  const target = open[open.length - 1];
  // insert after the entry's last non-blank line
  const start = target.start;
  let end = start;
  for (let i = start + 1; i < parsed.lines.length; i++) {
    if (/^## /.test(parsed.lines[i])) break;
    if (parsed.lines[i].trim()) end = i;
  }
  parsed.lines.splice(end + 1, 0, `Answer: ${text}`);
  const tmp = file + '.tmp';
  fs.writeFileSync(tmp, parsed.lines.join('\n'));
  fs.renameSync(tmp, file);
  removeSkip(rootDir, issue);
  markReset(rootDir, issue);
  queueJira(rootDir, 'unblock', issue);
}

module.exports = { listQuestions, answerQuestion };
