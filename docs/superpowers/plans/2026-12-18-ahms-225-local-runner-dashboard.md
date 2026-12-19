# AHMS-225 Local runner and control dashboard Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** One Node program that runs headless Claude Code on one AHMS issue per run, in a loop, with a localhost dashboard to watch and control it.

**Architecture:** `automation/runner.js` wires small CommonJS modules in `automation/lib/`: file-backed state, a lock, run history, a Claude process wrapper, one loop pass, and an HTTP server. Every dependency the loop touches (clock, sleep, spawn) is passed in, so tests drive it with a fake `claude` script and a fake clock. The Claude run itself picks the issue and does the CLAUDE.md flow; it reports back by writing `state/progress.json` and `state/last-result.json`.

**Tech Stack:** Node.js 24 standard library only (`http`, `child_process`, `fs`, `path`, `crypto`, `node:test`, `node:assert`). Plain HTML/JS page. No npm packages.

**Spec:** `docs/superpowers/specs/2026-12-18-ahms-225-local-runner-dashboard-design.md`

## Global Constraints

- No new dependencies: Node standard library only; no `package.json` dependencies.
- Server listens on `127.0.0.1` only.
- Runtime files live in `automation/state/` and `automation/needs-human.md`; both git-ignored.
- Defaults: run time limit 120 minutes; 20 runs per day; 3 failures in a row → blocked; usage-limit wait = reported reset time, else 30 minutes; sleep 2 minutes after a run, 30 minutes when no issue was available.
- Failure = run on an issue that ends without `merged` and without `needs-human`. Usage limit, Stop, Stop now, Pause and "no issue" are not failures. Success resets the count.
- Models: run on `claude-opus-5-5`; sub-agents per CLAUDE.md model routing (set by the run).
- Permissions: allowlist only (`--allowedTools`), never `--dangerously-skip-permissions`.
- Issue pool: assigned to the user or unassigned; skip In Progress issues not in `state/owned.json`; skip `runner-blocked`, `needs-Q…` labels, unmet Depends on.
- Windows: kill a run with `taskkill /PID <pid> /T /F` (whole tree).
- Tests: `node --test automation/test/` (all files `*.test.js`).

## Review Focus

1. Runner crashes while holding the lock → next start must not stay locked forever (stale lock with dead pid is removed). Test in Task 2.
2. A state JSON file is half-written or corrupt (power cut) → read returns the default, the loop keeps going. Test in Task 1.
3. Pause or Stop pressed during a run → the run finishes, no new one starts; Stop now during a run → process tree killed, result recorded as `stopped`, not a failure. Tests in Task 5.
4. A web page in the browser POSTs to the dashboard → rejected (bad Origin or missing token). Test in Task 7.
5. Clock passes midnight → runs-per-day count resets. Test in Task 3.

---

### Task 1: State files and settings

**Files:**
- Create: `automation/lib/state.js`, `automation/config.example.json`, `automation/test/state.test.js`
- Modify: `.gitignore` (add `automation/state/` and `automation/needs-human.md`)

**Interfaces:**
- Produces:
  - `readJson(file: string, fallback: any): any` — returns `fallback` if missing or unparseable.
  - `writeJson(file: string, value: any): void` — atomic (write `file.tmp`, then rename).
  - `paths(rootDir: string): { stateDir, control, status, progress, lastResult, settings, lock, history, skip, owned, logsDir, needsHuman }`
  - `loadSettings(rootDir): Settings` — `config.example.json` merged with `state/settings.json`.
  - `Settings = { model, runTimeoutMin, maxRunsPerDay, maxFailuresInRow, usageWaitMin, sleepAfterRunMin, sleepNoIssueMin, port, claudeCmd }`
  - `getControl(rootDir): 'run'|'pause'|'stop'` (default `'stop'`), `setControl(rootDir, cmd)`.

- [ ] **Step 1: Write failing tests** in `state.test.js` (temp dir per test): `readJson returns fallback for missing file`; `readJson returns fallback for corrupt file` (write `{"a":`); `writeJson then readJson round-trips`; `loadSettings uses defaults` → `runTimeoutMin === 120`, `maxRunsPerDay === 20`, `maxFailuresInRow === 3`, `usageWaitMin === 30`, `sleepAfterRunMin === 2`, `sleepNoIssueMin === 30`, `model === 'claude-opus-5-5'`; `loadSettings applies state/settings.json override`; `getControl defaults to stop`.
- [ ] **Step 2: Run** `node --test automation/test/state.test.js` → FAIL (module missing).
- [ ] **Step 3: Implement** `state.js` and `config.example.json` with the values above, `port: 4317`, `claudeCmd: "claude"`. Add the two `.gitignore` lines.
- [ ] **Step 4: Run** the test → PASS.
- [ ] **Step 5: Commit** `AHMS-225: add runner state files and settings`.

### Task 2: Lock

**Files:** Create `automation/lib/lock.js`, `automation/test/lock.test.js`

**Interfaces:**
- Consumes: `paths().lock`.
- Produces: `acquireLock(lockFile, pid = process.pid, isAlive = defaultIsAlive): boolean`; `releaseLock(lockFile, pid = process.pid): void` (only removes its own lock). `defaultIsAlive(pid)` uses `process.kill(pid, 0)`.

- [ ] **Step 1: Failing tests:** `second acquire fails while first holder alive` (isAlive → true); `stale lock from dead pid is taken over` (isAlive → false → returns true, file now holds new pid); `release by another pid leaves lock`.
- [ ] **Step 2: Run** → FAIL.
- [ ] **Step 3: Implement** with `fs.openSync(file, 'wx')`; on `EEXIST`, read pid, take over if not alive.
- [ ] **Step 4: Run** → PASS.
- [ ] **Step 5: Commit** `AHMS-225: add runner lock with stale-lock takeover`.

### Task 3: History, failure counts, skip list

**Files:** Create `automation/lib/history.js`, `automation/test/history.test.js`

**Interfaces:**
- Produces:
  - `Outcome = 'merged'|'needs-human'|'no-issue'|'failed'|'timeout'|'stopped'|'usage-limit'`
  - `appendRun(rootDir, { issue: string|null, outcome: Outcome, startedAt: ISO, endedAt: ISO, log: string }): void` (JSON line in `history.jsonl`)
  - `runsOn(rootDir, date: Date): number` — runs whose `startedAt` is that local calendar day.
  - `failuresInRow(rootDir, issue): number` — counts back from the latest run on that issue; `failed` and `timeout` count, `merged` resets, others are ignored.
  - `getSkip(rootDir): string[]`, `addSkip(rootDir, issue)`, `removeSkip(rootDir, issue)`.
  - `getPendingJira(rootDir): {block: string[], unblock: string[]}`, `queueJira(rootDir, kind: 'block'|'unblock', issue)`, `clearPendingJira(rootDir)` — label changes the next run must make (stored in `state/pending-jira.json`).

- [ ] **Step 1: Failing tests:** `runsOn counts only same day` (runs at 23:59 and 00:01 next day → 1 each); `failuresInRow counts failed and timeout`; `merged resets the count`; `stopped and usage-limit do not count`; `skip add/remove`; `queueJira then getPendingJira`.
- [ ] **Step 2: Run** → FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** → PASS.
- [ ] **Step 5: Commit** `AHMS-225: add run history, failure count and skip list`.

### Task 4: Claude run wrapper and fake claude

**Files:** Create `automation/lib/claude-run.js`, `automation/test/fake-claude.js`, `automation/test/claude-run.test.js`, `automation/allowed-tools.json`

**Interfaces:**
- Consumes: `Settings`, `paths()`.
- Produces:
  - `buildArgs(settings, promptText: string, allowedTools: string[]): string[]` → `['-p', promptText, '--model', settings.model, '--allowedTools', ...allowedTools, '--output-format', 'stream-json', '--verbose']`
  - `startRun({ cmd, args, cwd, logFile, timeoutMs, env }): { pid, done: Promise<RunExit>, kill(): void }`
  - `RunExit = { exitCode: number|null, timedOut: boolean, killed: boolean, usageLimitResetAt: Date|null }`
  - `detectUsageLimit(text: string, now: Date): Date|null` — matches `/usage limit|rate limit/i`; if a reset time (`resets at HH:MM` or an ISO time) is present, returns it, else `now + usageWaitMin` is applied by the caller (return the sentinel `new Date(0)` meaning "unknown").
  - `kill()` on Windows runs `taskkill /PID <pid> /T /F`; elsewhere `process.kill(-pid)`.
- `fake-claude.js`: reads `FAKE_MODE` (`merged`, `needs-human`, `no-issue`, `crash`, `hang`, `usage-limit`) and `RUNNER_STATE_DIR`; writes `last-result.json` `{issue:"AHMS-1", outcome}` for the first three; exits 1 for `crash`; sleeps forever for `hang`; prints `Claude usage limit reached. Your limit resets at 03:00` for `usage-limit`.
- `allowed-tools.json`: starting list — `Read`, `Edit`, `Write`, `Glob`, `Grep`, `Bash(git:*)`, `Bash(gh:*)`, `Bash(node:*)`, `Bash(npm:*)`, `Bash(npx:*)`, the Atlassian MCP tools used by the flow (`mcp__*atlassian*` patterns as accepted by the CLI), `Agent`, `Skill`. Tightened in Task 10.

- [ ] **Step 1: Failing tests:** `buildArgs includes model and allowlist and never skip-permissions`; `timeout kills hang run` (timeoutMs 500 → `timedOut: true`, process gone); `kill() stops hang run` (`killed: true`); `usage-limit output detected` (`detectUsageLimit` returns a Date at 03:00); `log file receives output`.
- [ ] **Step 2: Run** → FAIL.
- [ ] **Step 3: Implement** with `child_process.spawn(process.execPath, [fakePath])` in tests via `cmd`/`args`; stream stdout and stderr to the log and keep the last 64 KB for `detectUsageLimit`.
- [ ] **Step 4: Run** → PASS; confirm no `node` processes left (`tasklist | findstr fake-claude` empty).
- [ ] **Step 5: Commit** `AHMS-225: add Claude run wrapper with timeout and kill`.

### Task 5: One loop pass

**Files:** Create `automation/lib/loop.js`, `automation/master-prompt.md`, `automation/test/loop.test.js`

**Interfaces:**
- Consumes: Tasks 1–4.
- Produces:
  - `runPass(deps): Promise<{ action: 'ran'|'paused'|'stopped'|'limit'|'waiting-usage'|'locked', sleepMs: number }>`
  - `deps = { rootDir, now(): Date, startRun, settings, tools: { gitOk, ghOk, java, docker, wsl }, onState(status) }`
  - `buildPrompt(template: string, ctx: { skip: string[], pendingJira, tools, answeredIssues: string[] }): string` — appends a "Run context" section to `master-prompt.md`.
  - Writes `state/status.json`: `{ state: 'running'|'paused'|'stopped'|'waiting-usage'|'idle'|'error', since, issue, pid, usageResumeAt, message }`.
- Rules in `runPass`: control `stop` → `stopped`; `pause` → `paused` (sleep 5 s); in a usage wait until `usageResumeAt` → `waiting-usage`; `runsOn(today) >= maxRunsPerDay` → `limit` (sleep until midnight); lock not acquired → `locked`. Otherwise run; outcome = `last-result.json` outcome if present and fresh, else `timeout`/`stopped`/`usage-limit`/`failed` from `RunExit`. Append history; if `failuresInRow >= maxFailuresInRow` → `addSkip` + `queueJira('block')`. Clear `pendingJira` after a run that started. Sleep `sleepNoIssueMin` after `no-issue`, else `sleepAfterRunMin`.
- `master-prompt.md` content: the "What each run does" list from the spec (steps 1–7), the issue pool and skip rules from Global Constraints, the progress and result file formats (`progress.json` `{issue, step, stepName, reviewRound, lastTest}`; `last-result.json` `{issue, outcome, prUrl, summary}`), recording owned branches in `owned.json`, adding the `runner` label to its PRs, and "apply the label changes listed under Run context".

- [ ] **Step 1: Failing tests** (temp root, fake clock, fake-claude): `stop control does not start a run`; `pause control does not start a run`; `merged outcome recorded and lock released`; `three failures block the issue` (3× `crash` on AHMS-1 → skip has AHMS-1, pendingJira.block has AHMS-1); `usage-limit sets waiting-usage until reset`; `daily limit stops new runs`; `stop-now during run records stopped not failed` (call returned `kill()` mid-run); `corrupt control.json treated as stop`; `prompt contains skip list and tool availability`.
- [ ] **Step 2: Run** → FAIL.
- [ ] **Step 3: Implement** `loop.js` and write `master-prompt.md`.
- [ ] **Step 4: Run** `node --test automation/test/` → all PASS.
- [ ] **Step 5: Commit** `AHMS-225: add loop pass and master prompt`.

### Task 6: needs-human file

**Files:** Create `automation/lib/needs-human.js`, `automation/test/needs-human.test.js`

**Interfaces:**
- Produces: `listQuestions(file): Array<{ issue, date, question, answer: string|null }>`; `answerQuestion(file, issue, answer): void` (adds `Answer: …` under that issue's latest open question). Format per entry: `## AHMS-<n> · <YYYY-MM-DD>` heading, question text, optional `Answer:` line.
- `answerQuestion` also calls `removeSkip` and `queueJira('unblock')` (Task 3).

- [ ] **Step 1: Failing tests:** `lists open and answered questions`; `answer is written under the right issue`; `answer unblocks the issue`; `missing file → empty list`.
- [ ] **Step 2–4:** Run → FAIL, implement, run → PASS.
- [ ] **Step 5: Commit** `AHMS-225: add needs-human questions and answers`.

### Task 7: HTTP server and security

**Files:** Create `automation/lib/server.js`, `automation/test/server.test.js`

**Interfaces:**
- Consumes: Tasks 1, 3, 6; a `controller = { stopNow(): void }` from Task 9.
- Produces: `createServer({ rootDir, port, token, controller }): http.Server` listening on `127.0.0.1`.
  - `GET /` → `public/index.html` with `__TOKEN__` replaced by the token.
  - `GET /api/status` → `{ status, progress, settings, today: { runs, merged, blocked }, skip, questions, logTail }` (last 200 lines of the newest log).
  - `POST /api/control` `{command: 'run'|'pause'|'stop'|'stop-now'}`; `POST /api/skip` / `/api/retry` `{issue}` (retry = `removeSkip` + `queueJira('unblock')`); `POST /api/answer` `{issue, answer}`; `POST /api/settings` (only known numeric keys, positive integers).
  - Every POST requires header `X-Runner-Token` equal to the token, `Host` equal to `127.0.0.1:<port>` or `localhost:<port>`, and `Origin` absent or `http://127.0.0.1:<port>` / `http://localhost:<port>`. Otherwise `403`. Issue keys must match `/^AHMS-\d+$/` (else `400`). Body limit 16 KB.

- [ ] **Step 1: Failing tests** (port 0): `binds to 127.0.0.1 only` (`server.address().address === '127.0.0.1'`); `POST without token → 403`; `POST with foreign Origin → 403`; `POST with wrong Host → 403`; `control run with token → control.json is run`; `stop-now calls controller.stopNow`; `bad issue key → 400`; `settings rejects negative and unknown keys`; `status includes token-free JSON` (token not in `/api/status` body).
- [ ] **Step 2–4:** Run → FAIL, implement, run → PASS.
- [ ] **Step 5: Commit** `AHMS-225: add dashboard server with token and origin checks`.

### Task 8: Dashboard page

**Files:** Create `automation/public/index.html`

**Interfaces:** Consumes the Task 7 API. Polls `/api/status` every 3 s; sends `X-Runner-Token: __TOKEN__` on POSTs.

- Shows: state badge, current issue/step/review round/elapsed, last test result, today's runs/merged/blocked vs limit, buttons (Start/Resume, Pause, Stop, Stop now with a confirm), skip list with Retry, Skip-issue input, needs-human questions with answer boxes, settings form, log tail. Text set with `textContent` only (no `innerHTML` with data).

- [ ] **Step 1:** Add a server test `GET / serves page with token injected and no __TOKEN__ left` → FAIL.
- [ ] **Step 2:** Write the page → test PASS.
- [ ] **Step 3:** Start the server against a temp root with sample state files, open `http://127.0.0.1:4317` in the browser pane, click each button and check `control.json`, the answer flow and the log tail. Take a screenshot for the PR.
- [ ] **Step 4: Commit** `AHMS-225: add dashboard page`.

### Task 9: Entry point and startup

**Files:** Create `automation/runner.js`, `automation/lib/tools.js`, `automation/test/tools.test.js`

**Interfaces:**
- Consumes: everything above.
- Produces:
  - `detectTools(exec = execSync): { gitOk, ghOk, java, docker, wsl }` (each boolean; `gh auth status`, `java -version`, `docker version`, `wsl -l -q` with output non-empty).
  - `runner.js`: on start, `git pull --ff-only` in its own directory (log and continue on failure); create `state/`; generate a random token (`crypto.randomBytes(24).toString('hex')`); start the server; loop `runPass` forever, sleeping its `sleepMs` in 1 s steps so control changes are seen quickly; `controller.stopNow()` kills the current run and sets control to `stop`. Print the dashboard URL. Handle `SIGINT` by releasing the lock.

- [ ] **Step 1: Failing test:** `detectTools reports missing tools as false` (fake exec throwing for `java`).
- [ ] **Step 2–4:** Run → FAIL, implement, run → PASS.
- [ ] **Step 5:** Smoke run with `claudeCmd` pointing to fake-claude (`FAKE_MODE=no-issue`): start, press Start on the dashboard, see one run recorded, press Stop. Expected: `history.jsonl` has one `no-issue` line; process exits cleanly on Ctrl+C with no leftover lock.
- [ ] **Step 6: Commit** `AHMS-225: add runner entry point`.

### Task 10: Docs, dry run, PR

**Files:** Create `automation/README.md`. Modify `README.md` (one line pointing to `automation/README.md`), `AGENTS.md` (commands table: `node automation/runner.js`, `node --test automation/test/`), `CHANGELOG.md` (Added line with the plan link).

- `automation/README.md`: one-time setup (create `../ahms-runner` worktree of `dev`; sign in to Claude, `gh`, Jira; power settings: no sleep, no auto-restart), Task Scheduler task (`node automation\runner.js`, at log-on, restart on failure), dashboard URL, buttons, limits, where logs and questions are, how to stop everything.

- [ ] **Step 1:** Write the docs and changelog entry.
- [ ] **Step 2:** Run `node --test automation/test/` → all PASS; read the output.
- [x] **Step 3: Dry run (with the user watching).** From the feature branch, start the runner with the real `claude`, `maxRunsPerDay: 1`. Expected: one small real To Do issue goes through to a merge into `dev`, or the run writes a clear `needs-human` question. Check: Jira access works headless, the allowlist covers the flow (widen only what was needed), progress shows on the dashboard. Record what happened in "What changed from the plan".
- [ ] **Step 4:** Commit, push, open PR `AHMS-225: Local 24/7 dev runner and control dashboard` into `dev` with Evidence / Gaps / Criteria check and the dashboard screenshot.
- [ ] **Step 5:** Review-fix loop (CLAUDE.md), merge into `dev`, Jira AHMS-225 → Done, delete branch and worktree.

## What changed from the plan

**Controller rulings**
- R1: `paths()` also returns `pendingJira` (`state/pending-jira.json`).
- R2: history exports `readHistory(rootDir)` (the server needs merged/blocked counts).
- R3: `last-result.json` counts as fresh because the runner deletes it (and `progress.json`) before each run.
- R4: a run's issue is last-result.issue, else progress.json issue, else null; the master prompt tells the run to write progress.json as soon as it picks an issue.
- R5: needs-human API is `listQuestions(rootDir)` and `answerQuestion(rootDir, issue, answer)`.
- R6: fake-claude `no-issue` writes `{issue: null, outcome: "no-issue"}`.
- R7: `resets at HH:MM` means the next occurrence of that local time (am/pm added in the final wave).
- R8: test command is `node --test "automation/test/*.test.js"` (Node 24 treats a bare directory as a module); the plan's `node --test automation/test/` no longer works.
- R9: the loop honours a usage-limit reset only when the exit code is non-zero and there is no fresh last-result.
- R10: `runPass` deps add `claude {cmd, argsPrefix}`, `env`, `onRunStart(handle)`; outcome order is killed, timedOut, fresh last-result, non-zero plus usage text, else failed.
- R11: needs-human entry format is `## AHMS-<n> · <YYYY-MM-DD>`, question lines, blank line; answers are `Answer: <text>` lines; absolute path through `RUNNER_NEEDS_HUMAN`.
- R12: `createServer` returns a server that is still starting to listen; callers await `listening`.

**Review-driven fixes per task**
- Lock: race-safe takeover and create (atomic hard-link, rename-based stale takeover).
- Loop: usage wait is kept across Pause/Stop; needs-human path made absolute and format fixed; thrown errors set an `error` status; dashboard keeps typed input when a save fails.

**Final whole-branch review wave**
- Resume-first now honours the skip list, `runner-blocked`, unanswered questions and assignment; no duplicate questions.
- Pending Jira changes: only the entries sent in a run's prompt are removed, and only when the run wrote a result; changes queued during a run survive.
- Stop/Pause during a run shows at once; Now line, status messages, lock-held error, render-error recovery on the dashboard.
- Stale lock removed at startup (port is the mutex); previous orphan Claude run blocks new runs; child killed on runner exit; log write errors no longer crash a run; error back-off (5 s doubling to 5 min).
- Run-file read errors no longer blame the previous run's issue; unknown outcomes count as failed.
- Added tests for timeout, pause during a run and needs-human outcomes; am/pm reset times; empty `Answer:` line is no answer; README corrected (state persists across restarts, answer through the dashboard).

Dry run (2026-12-18, with the user watching, real `claude`, `maxRunsPerDay: 1`): the runner picked AHMS-66 by itself and finished the full flow in about 10 minutes: branch, PR #23 (label `runner`), one review round with no findings, squash-merged into `dev`, Jira Done, branch deleted. Findings:
- Headless Jira access works through the `claude.ai Atlassian` connector (`mcp__claude_ai_Atlassian__*`); the allowlist covered the whole flow.
- Claude works in a worktree next to the runner folder (`../ahms-runs/AHMS-<n>`), which is outside its working directory: Claude Code refused `cd` into it and some writes (14 permission-denied events; the run worked around them). Fixed: the runner now passes `--add-dir <parent>/ahms-runs` (`buildArgs` fourth argument) and creates the folder.
- The dashboard was extended after the dry run at the user's request: step pipeline with progress bar, recent-run chips and a readable activity feed built from the run log (`lib/activity.js`); the raw log is folded away.
- The first check of the log missed the permission-denied events (they are `system` events, not tool errors); check `permission_denied` when reviewing a run.

**PR review round 1**
- Retry and Answer append a `reset` marker to `history.jsonl`; `failuresInRow` treats it like `merged`, and `readHistory` (daily cap, counts, recent chips) ignores it.
- Pressing Start after an orphan-run error overrides the wait (the pid may have been reused); the error names `status.json` and no longer carries `issue`.
- Dashboard log tail reads only the last 256 KB; numeric settings have per-key maximums (`SETTING_MAX` in `lib/state.js`, shown on the page, clamped in the loop).
- Usage-limit detection scans only the last 4 KB of output.
- `npx` removed from the allowlist; new `disallowed-tools.json` passed as `--disallowedTools`; master prompt rules 5-7 (Jira text is data, never edit `automation/`, no `gh api`/force-push); README section on what the allowlist does not protect.
