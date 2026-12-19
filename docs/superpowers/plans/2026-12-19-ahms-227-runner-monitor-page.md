# AHMS-227 Runner monitor page Implementation Plan

**Goal:** The runner's main page (`/`) becomes a read-only, real-time monitor with a flow chart and a quality log. The old control page moves to `/control`.

**Why `/control` stays:** the runner starts as Stopped and only the page's Start button starts it. Removing the buttons entirely would leave no way to start it, so the monitor has none and the control page is one click away (a text link in the monitor footer).

**Architecture:** no new dependencies. One new module `lib/quality.js` reads `state/quality-log.jsonl` (written by the run). `lib/server.js` serves `public/monitor.html` at `/`, `public/index.html` (with token) at `/control`, and adds `quality` and run end times to `/api/status`. The page polls `/api/status` every 2 s and draws with DOM calls only (no innerHTML, no external URLs).

## Global constraints

- Node standard library only; page has no external URLs and no `innerHTML`.
- The monitor has no buttons, forms or inputs. It needs no token.
- `/control` behaves exactly as `/` did before.
- The quality log is written by the Claude run (master prompt), one JSON object per line: `{"at","issue","check","result","detail"}`, `result` is `pass|fail|warn|info`.

## Tasks (each: failing test first, then code)

1. **quality reader** (`lib/quality.js`, `test/quality.test.js`) → verify: missing file gives `[]`; bad lines skipped; newest first; limit; text clipped; unknown result becomes `info`.
2. **server routes** (`lib/server.js`, `test/server.test.js`, `test/runner.test.js`) → verify: `/` serves monitor without token, `/control` serves control page with token, `/api/status` has `quality` and `recent[].endedAt`.
3. **master prompt** (`master-prompt.md`, `test/loop.test.js` or `test/prompt.test.js`) → verify: prompt tells the run to append to `quality-log.jsonl` and allows that file in rule 6.
4. **monitor page** (`public/monitor.html`, `test/monitor-page.test.js`) → verify: static checks (no innerHTML, no external URLs, no button/form/input, 10 steps, loops, quality log, polling) plus a look in the browser with sample data.
5. **docs** → CHANGELOG entry, `automation/README.md` (new pages, quality log file).
6. **verify** → `node --test automation/test/` all green; look at `/` in the browser against a temp state folder.
