'use strict';
// Turns a run's stream-json log into short, readable activity items for the dashboard.
const fs = require('node:fs');
const path = require('node:path');

const MAX_TEXT = 240;
const MAX_TOOL_TEXT = 160;
const READ_BYTES = 512 * 1024; // enough for the latest events; never read a whole large log

function clip(s, n) {
  const t = String(s === undefined || s === null ? '' : s).replace(/\s+/g, ' ').trim();
  return t.length > n ? t.slice(0, n) + '\u2026' : t;
}

function toolText(name, input) {
  const i = input || {};
  const base = (p) => String(p || '').split(/[\\/]/).pop();
  if (name.startsWith('mcp__')) {
    const parts = name.split('__');
    const op = parts[parts.length - 1];
    const target = i.issueIdOrKey || i.jql || i.issue || i.query || '';
    return clip('Jira ' + op + (target ? ': ' + target : ''), MAX_TOOL_TEXT);
  }
  if (name === 'Agent') return clip('Sub-agent: ' + (i.description || i.subagent_type || ''), MAX_TOOL_TEXT);
  if (name === 'Skill') return clip('Skill: ' + (i.skill || ''), MAX_TOOL_TEXT);
  if (name === 'Read' || name === 'Edit' || name === 'Write') return clip(name + ': ' + base(i.file_path), MAX_TOOL_TEXT);
  if (name === 'Glob' || name === 'Grep') return clip(name + ': ' + (i.pattern || ''), MAX_TOOL_TEXT);
  if (name === 'Bash') return clip('Bash: ' + (i.description || i.command || ''), MAX_TOOL_TEXT);
  return clip(name, MAX_TOOL_TEXT);
}

function summarize(ev) {
  if (!ev || typeof ev !== 'object') return [];
  if (ev.type === 'assistant' && ev.message && Array.isArray(ev.message.content)) {
    const out = [];
    for (const c of ev.message.content) {
      if (c.type === 'text' && c.text && c.text.trim()) out.push({ kind: 'say', text: clip(c.text, MAX_TEXT) });
      else if (c.type === 'tool_use') out.push({ kind: 'tool', text: toolText(String(c.name || ''), c.input) });
    }
    return out;
  }
  if (ev.type === 'system' && ev.subtype === 'permission_denied') {
    return [{ kind: 'denied', text: clip((ev.tool_name || 'Tool') + ' denied: ' + (ev.message || ''), MAX_TOOL_TEXT) }];
  }
  if (ev.type === 'user' && ev.message && Array.isArray(ev.message.content)) {
    const out = [];
    for (const c of ev.message.content) {
      if (c.type === 'tool_result' && c.is_error) {
        const body = typeof c.content === 'string' ? c.content : JSON.stringify(c.content);
        out.push({ kind: 'error', text: clip('Tool error: ' + body, MAX_TOOL_TEXT) });
      }
    }
    return out;
  }
  if (ev.type === 'result') return [{ kind: 'result', text: clip('Finished: ' + (ev.result || ''), MAX_TEXT) }];
  return [];
}

// Logs are named `<time>-s<n>.log`; older logs have no suffix and count as slot 1.
function logSlot(name) {
  const m = /-s(\d+)\.log$/.exec(name);
  return m ? Number(m[1]) : 1;
}

function newestLog(logsDir, slot) {
  let names;
  try {
    names = fs.readdirSync(logsDir);
  } catch {
    return null;
  }
  let best = null;
  for (const name of names) {
    if (slot !== undefined && logSlot(name) !== slot) continue;
    const file = path.join(logsDir, name);
    const st = fs.statSync(file, { throwIfNoEntry: false });
    if (st && st.isFile() && (!best || st.mtimeMs > best.mtimeMs)) best = { file, size: st.size, mtimeMs: st.mtimeMs };
  }
  return best;
}

function readActivity(logsDir, limit, slot) {
  const best = newestLog(logsDir, slot);
  if (!best) return [];
  let text = '';
  try {
    const fd = fs.openSync(best.file, 'r');
    try {
      const start = Math.max(0, best.size - READ_BYTES);
      const buf = Buffer.alloc(best.size - start);
      fs.readSync(fd, buf, 0, buf.length, start);
      text = buf.toString('utf8');
      if (start > 0) text = text.slice(text.indexOf('\n') + 1); // drop a cut first line
    } finally {
      fs.closeSync(fd);
    }
  } catch {
    return [];
  }
  const items = [];
  for (const l of text.split(/\r?\n/)) {
    if (!l) continue;
    let ev;
    try {
      ev = JSON.parse(l);
    } catch {
      continue; // half-written or non-JSON line
    }
    items.push(...summarize(ev));
  }
  return items.slice(-limit);
}

module.exports = { summarize, readActivity, logSlot };
