'use strict';
const http = require('node:http');
const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const { readJson, writeJson, paths, slotPaths, loadSettings, getControl, setControl, bumpWake, SETTING_MAX, MAX_SLOTS } = require('./state');
const { readHistory, runsOn, getSkip, addSkip, removeSkip, queueJira, markReset } = require('./history');
const { listQuestions, answerQuestion } = require('./needs-human');
const { readActivity, logSlot } = require('./activity');
const { createCoordinator } = require('./slots');
const { readQuality } = require('./quality');
const { computeKpi } = require('./kpi');

const BIND_HOST = '127.0.0.1';
const MAX_BODY_BYTES = 16 * 1024;
const LOG_TAIL_LINES = 200;
const LOG_TAIL_BYTES = 256 * 1024; // never read a whole large log on each poll
const ACTIVITY_ITEMS = 40;
const RECENT_RUNS = 8;
const QUALITY_ITEMS = 100;
const KPI_QUALITY_ITEMS = 5000; // the quality reader still stops at its own byte limit
const ISSUE_KEY = /^AHMS-\d+$/;
const SETTING_KEYS = Object.keys(SETTING_MAX);
const PAGE_CSP = "default-src 'self'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; frame-ancestors 'none'";

class HttpError extends Error {
  constructor(status, message) {
    super(message);
    this.status = status;
  }
}

function sameDay(iso, now) {
  const d = new Date(iso);
  return d.getFullYear() === now.getFullYear() && d.getMonth() === now.getMonth() && d.getDate() === now.getDate();
}

function newestLogTail(logsDir, slot) {
  let names;
  try {
    names = fs.readdirSync(logsDir);
  } catch {
    return '';
  }
  let best = null;
  for (const name of names) {
    if (logSlot(name) !== slot) continue;
    const file = path.join(logsDir, name);
    const st = fs.statSync(file, { throwIfNoEntry: false });
    if (st && st.isFile() && (!best || st.mtimeMs > best.mtimeMs)) best = { file, size: st.size, mtimeMs: st.mtimeMs };
  }
  if (!best) return '';
  let text = '';
  try {
    const fd = fs.openSync(best.file, 'r');
    try {
      const start = Math.max(0, best.size - LOG_TAIL_BYTES);
      const buf = Buffer.alloc(best.size - start);
      fs.readSync(fd, buf, 0, buf.length, start);
      text = buf.toString('utf8');
      if (start > 0) text = text.slice(text.indexOf('\n') + 1); // drop a cut first line
    } finally {
      fs.closeSync(fd);
    }
  } catch {
    return '';
  }
  return text.split(/\r?\n/).slice(-LOG_TAIL_LINES).join('\n');
}

function safeEqual(a, b) {
  const x = Buffer.from(String(a));
  const y = Buffer.from(String(b));
  return x.length === y.length && crypto.timingSafeEqual(x, y);
}

function readBody(req) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    let size = 0;
    let tooBig = false;
    req.on('data', (c) => {
      size += c.length;
      if (size > MAX_BODY_BYTES) tooBig = true;
      else chunks.push(c);
    });
    req.on('end', () => {
      if (tooBig) return reject(new HttpError(413, 'body too large'));
      try {
        const v = JSON.parse(Buffer.concat(chunks).toString('utf8') || '{}');
        if (!v || typeof v !== 'object' || Array.isArray(v)) throw new Error('not an object');
        resolve(v);
      } catch {
        reject(new HttpError(400, 'invalid JSON'));
      }
    });
    req.on('error', reject);
  });
}

function issueOf(body) {
  if (typeof body.issue !== 'string' || !ISSUE_KEY.test(body.issue)) throw new HttpError(400, 'invalid issue key');
  return body.issue;
}

function createServer({ rootDir, port, token, controller, coord }) {
  const p = paths(rootDir);
  const slotCount = () => (controller && controller.slotCount ? controller.slotCount() : 1);
  const coordinator = coord || createCoordinator({ rootDir, now: () => new Date() });
  let boundPort = port;

  const hostOk = (host) => host === `127.0.0.1:${boundPort}` || host === `localhost:${boundPort}`;
  const originOk = (origin) =>
    origin === undefined || origin === `http://127.0.0.1:${boundPort}` || origin === `http://localhost:${boundPort}`;

  function send(res, status, body, headers) {
    res.writeHead(status, headers);
    res.end(body);
  }
  const sendJson = (res, status, obj) =>
    send(res, status, JSON.stringify(obj), { 'Content-Type': 'application/json', 'Cache-Control': 'no-store' });

  function status() {
    const now = new Date();
    const history = readHistory(rootDir);
    const todays = history.filter((r) => sameDay(r.startedAt, now));
    const { claudeCmd, ...settings } = loadSettings(rootDir);
    const questions = listQuestions(rootDir);
    const slotNumbers = [];
    for (let n = 1; n <= MAX_SLOTS; n++) {
      const st = readJson(slotPaths(rootDir, n).status, { state: 'stopped' });
      if (n <= slotCount() || st.state === 'running') slotNumbers.push(n);
    }
    const slots = slotNumbers.map((n) => {
      const sp = slotPaths(rootDir, n);
      return {
        slot: n,
        status: readJson(sp.status, { state: 'stopped' }),
        progress: readJson(sp.progress, null),
        activity: readActivity(p.logsDir, ACTIVITY_ITEMS, n),
        logTail: newestLogTail(p.logsDir, n),
      };
    });
    const main = slots.find((s) => s.status.state === 'running') || slots[0];
    const usageResumeAt = (readJson(p.usageWait, null) || {}).resumeAt;
    const control = getControl(rootDir);
    const global = coordinator.globalState({
      slotStatuses: slots.map((s) => ({ slot: s.slot, state: s.status.state, message: s.status.message })),
      control,
      usageResumeAt,
    });
    return {
      status: { ...main.status, ...global, control, ...(global.state === 'waiting-usage' ? { usageResumeAt } : {}) },
      progress: main.progress,
      slots,
      settings,
      limits: SETTING_MAX,
      kpi: computeKpi({
        history, quality: readQuality(rootDir, KPI_QUALITY_ITEMS), questions, skip: getSkip(rootDir), now,
        slots: slotCount(),
        running: slots.filter((s) => s.status.state === 'running').map((s) => ({ startedAt: s.status.since })),
      }),
      today: {
        runs: runsOn(rootDir, now),
        merged: todays.filter((r) => r.outcome === 'merged').length,
        blocked: getSkip(rootDir).length,
      },
      skip: getSkip(rootDir),
      questions,
      logTail: main.logTail,
      activity: main.activity,
      quality: readQuality(rootDir, QUALITY_ITEMS),
      recent: history.slice(-RECENT_RUNS).reverse().map((r) => ({ issue: r.issue, outcome: r.outcome, startedAt: r.startedAt, endedAt: r.endedAt })),
    };
  }

  const posts = {
    '/api/control': (body) => {
      if (['run', 'pause', 'stop'].includes(body.command)) {
        setControl(rootDir, body.command);
        if (body.command === 'run') bumpWake(rootDir); // Start/Resume also wakes sleeping slots when already running
      }
      else if (body.command === 'stop-now') controller.stopNow();
      else if (body.command === 'reset') {
        try {
          controller.reset();
        } catch (e) {
          if (e && e.code === 'BUSY') throw new HttpError(409, 'a run is going; stop it first');
          throw e;
        }
      }
      else throw new HttpError(400, 'unknown command');
    },
    '/api/skip': (body) => addSkip(rootDir, issueOf(body)),
    '/api/retry': (body) => {
      const issue = issueOf(body);
      removeSkip(rootDir, issue);
      markReset(rootDir, issue);
      queueJira(rootDir, 'unblock', issue);
      bumpWake(rootDir);
    },
    '/api/answer': (body) => {
      const issue = issueOf(body);
      try {
        answerQuestion(rootDir, issue, body.answer);
      } catch (e) {
        throw new HttpError(400, e.message);
      }
      bumpWake(rootDir);
    },
    '/api/settings': (body) => {
      const keys = Object.keys(body);
      if (!keys.length) throw new HttpError(400, 'no settings given');
      for (const k of keys) {
        if (!SETTING_KEYS.includes(k)) throw new HttpError(400, `unknown setting: ${k}`);
        if (!Number.isInteger(body[k]) || body[k] <= 0) throw new HttpError(400, `${k} must be a positive integer`);
        if (body[k] > SETTING_MAX[k]) throw new HttpError(400, `${k} must be between 1 and ${SETTING_MAX[k]}`);
      }
      writeJson(p.settings, { ...readJson(p.settings, {}), ...body });
    },
  };

  async function handle(req, res) {
    if (!hostOk(req.headers.host)) throw new HttpError(403, 'forbidden');
    const url = new URL(req.url, 'http://x').pathname;
    if (req.method === 'GET') {
      if (url === '/api/status') return sendJson(res, 200, status());
      // One page holds the monitor and the controls. The token is put in it: the server is localhost-only
      // and the Host check above already refuses other names (DNS rebinding).
      if (url === '/control') return send(res, 302, '', { Location: '/', 'Cache-Control': 'no-store' });
      if (url === '/') {
        let html;
        try {
          html = fs.readFileSync(path.join(rootDir, 'public', 'monitor.html'), 'utf8');
        } catch {
          throw new HttpError(404, 'not found');
        }
        return send(res, 200, html.split('__TOKEN__').join(token), {
          'Content-Type': 'text/html; charset=utf-8',
          'Cache-Control': 'no-store',
          'X-Frame-Options': 'DENY',
          'Content-Security-Policy': PAGE_CSP,
        });
      }
      throw new HttpError(404, 'not found');
    }
    if (req.method === 'POST') {
      if (!originOk(req.headers.origin)) throw new HttpError(403, 'forbidden');
      const sent = req.headers['x-runner-token'];
      if (typeof sent !== 'string' || !safeEqual(sent, token)) throw new HttpError(403, 'forbidden');
      const action = Object.prototype.hasOwnProperty.call(posts, url) ? posts[url] : null;
      if (!action) throw new HttpError(404, 'not found');
      action(await readBody(req));
      return sendJson(res, 200, { ok: true });
    }
    throw new HttpError(404, 'not found');
  }

  const server = http.createServer((req, res) => {
    handle(req, res).catch((e) => {
      const known = e instanceof HttpError;
      req.resume();
      sendJson(res, known ? e.status : 500, { error: known ? e.message : 'internal' });
    });
  });
  server.listen(port, BIND_HOST, () => {
    boundPort = server.address().port;
  });
  return server;
}

module.exports = { createServer };
