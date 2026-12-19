# AHMS-230: Runner Reset and parallel slots — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** One runner runs 1–3 Claude runs at once ("slots") on different issues, and the control page gets a Reset button that clears errors and stuck state while keeping all work.

**Architecture:** An in-memory coordinator (`lib/slots.js`) shared by all slot loops in `runner.js` decides who may start (one slot picking at a time), which issues are taken, and which slot holds the pending Jira label list. `runPass` becomes per-slot (own progress/result/status files under `state/slots/<n>/`). The lock is taken once at runner start. The server gains `reset` and a `slots[]` status.

**Tech Stack:** Node.js 24 standard library only, `node:test`. Run tests from `automation/`: `node --test test/`.

**Spec:** [docs/superpowers/specs/2026-12-19-ahms-230-runner-reset-parallel-slots-design.md](../specs/2026-12-19-ahms-230-runner-reset-parallel-slots-design.md)

## Global Constraints

- Node standard library only; no new dependencies.
- `parallelRuns`: integer 1–3, default 3. `pickTimeoutMin`: default 10, max 60.
- Per-slot files under `state/slots/<n>/`: `status.json`, `progress.json`, `last-result.json`. Shared: `control.json`, `settings.json`, `skip.json`, `owned.json`, `pending-jira.json`, `history.jsonl`, `quality-log.jsonl`, `usage-wait.json`, `needs-human.md`.
- Run env: `RUNNER_SLOT_DIR` (slot folder, absolute), `RUNNER_STATE_DIR` (shared state folder, absolute), `RUNNER_NEEDS_HUMAN`.
- Log file name: `<ISO time with : and . replaced by ->-s<n>.log`.
- Reset never deletes branches, PRs, `owned.json`, history, skip list, pending Jira, `needs-human.md`, settings or logs. Refused (HTTP 409) while any run is going.
- `/` (monitor) stays read-only with no token.
- Existing tests are changed only where the spec changes the behaviour (lock per process, per-slot files); none are dropped without a replacement that checks the same guarantee.

## Review Focus

1. Lowering `parallelRuns` while slot 3 runs: slot 3 finishes its run, then starts no more; nothing is killed. → test in Task 4.
2. Reset pressed while a run is going: 409, no file changed. → test in Task 5.
3. A run whose `progress.json` names an issue another slot holds: that slot's status shows an error naming both slots; the run is not killed. → test in Task 3.
4. A run that never writes `progress.json`: after `pickTimeoutMin` the next slot may start. → test in Task 2.
5. One slot hits the usage limit: no slot starts a new run until the reset time; slots already running keep running. → test in Task 3.

---

### Task 1: Slot paths, settings, migration

**Files:**
- Modify: `automation/lib/state.js`, `automation/config.example.json`, `automation/test/fake-claude.js`
- Test: `automation/test/state.test.js`

**Interfaces:**
- Produces: `slotPaths(rootDir, slot) -> {dir, status, progress, lastResult}`; `paths(rootDir)` gains `slotsDir`, `usageWait` (`state/usage-wait.json`); `SETTING_MAX` gains `parallelRuns: 3`, `pickTimeoutMin: 60`; `migrateSingleSlot(rootDir) -> boolean` (true if it moved files); `MAX_SLOTS = 3` exported.

- [ ] **Step 1: Failing tests** in `state.test.js`:
  - `slotPaths(root, 2).progress === path.join(root, 'state', 'slots', '2', 'progress.json')`; `paths(root).usageWait` ends with `usage-wait.json`.
  - `migrateSingleSlot`: with `state/status.json` and `state/progress.json` present and no `state/slots/1/`, returns true and both now exist in `state/slots/1/` and no longer in `state/`; called again returns false; with `state/slots/1/` already present, returns false and leaves old files.
  - `loadSettings` on the committed `config.example.json` gives `parallelRuns === 3` and `pickTimeoutMin === 10`.
- [ ] **Step 2:** `node --test test/state.test.js` → new tests FAIL.
- [ ] **Step 3:** Implement. `migrateSingleSlot` moves `status.json`, `progress.json`, `last-result.json` (each only if present) with `fs.renameSync`. Add the two keys to `config.example.json`. `fake-claude.js` writes progress/last-result under `process.env.RUNNER_SLOT_DIR || RUNNER_STATE_DIR || ...` and supports `FAKE_ISSUE` (default `AHMS-1`) and a `progress-then-hang` mode that writes progress then hangs (already `hang`; keep, and use `FAKE_ISSUE` in it).
- [ ] **Step 4:** `node --test test/state.test.js` → PASS.
- [ ] **Step 5:** Commit `AHMS-230: add per-slot state paths and parallel settings`.

### Task 2: Coordinator

**Files:**
- Create: `automation/lib/slots.js`
- Test: `automation/test/slots.test.js`

**Interfaces:**
- Consumes: `slotPaths`, `readJson` from Task 1.
- Produces: `createCoordinator({ rootDir, now }) -> coord` with:
  - `tryBeginPick(slot, pickTimeoutMs) -> boolean` — true if no other slot is picking (a pick older than `pickTimeoutMs` counts as ended).
  - `endPick(slot)`; `isPicking(slot) -> boolean` (used by the loop to end the pick once progress names an issue).
  - `setRunning(slot, bool)`; `anyRunning() -> boolean`.
  - `takenIssues(exceptSlot) -> string[]` — issues in other slots' `progress.json` (or `last-result.json`) whose slot is running, plus `orphanIssues`.
  - `orphanIssues: string[]` (settable array).
  - `claimPendingJira(slot) -> boolean` — true if no other slot holds it; then `slot` holds it. `releasePendingJira(slot)`.
  - `globalState({ slotStatuses, control, usageResumeAt }) -> {state, message}` — precedence: `running` if any slot `running`; else `waiting-usage` if `usageResumeAt` is in the future; else `paused`/`stopped` from control (`pause`→paused, `stop`→stopped); else `error` if any slot `error`; else `idle`. When any slot is in error, `message` starts with `slot <n>: ` and that slot's message.

- [ ] **Step 1: Failing tests:** second `tryBeginPick` false while first picks; true after `endPick`; true after the timeout passes (advance fake clock past `pickTimeoutMs`); `takenIssues(1)` returns slot 2's progress issue only while slot 2 is running; `claimPendingJira(1)` true, `claimPendingJira(2)` false, after `releasePendingJira(1)` true; `globalState` cases for each precedence step, including `{slot 2 error, control run}` → `error` with message `slot 2: ...`.
- [ ] **Step 2:** `node --test test/slots.test.js` → FAIL (module missing).
- [ ] **Step 3:** Implement in plain in-memory maps.
- [ ] **Step 4:** → PASS.
- [ ] **Step 5:** Commit `AHMS-230: add slot coordinator`.

### Task 3: Per-slot runPass

**Files:**
- Modify: `automation/lib/loop.js`, `automation/master-prompt.md`
- Test: `automation/test/loop.test.js`

**Interfaces:**
- Consumes: Tasks 1–2.
- Produces: `runPass(deps)` where `deps` gains `slot` (integer, default 1) and `coord` (default: a fresh coordinator); returns `{action, sleepMs}` as today plus action `'waiting-pick'` when another slot is picking. `runPass` no longer takes or releases `runner.lock`. `buildPrompt(template, ctx)` ctx gains `takenIssues: string[]`, `slotDir: string`; prompt gains lines `- Slot folder (\`$RUNNER_SLOT_DIR\`, absolute): <dir>` and `- Issues taken by other slots (do not pick or resume these): <list>`.

- [ ] **Step 1: Failing tests** (update `setup()` to pass `slot: 1`; existing assertions move from `p.progress`/`p.lastResult`/`p.status` to `slotPaths(rootDir,1).*`):
  - slot 2 run writes and reads only `state/slots/2/*`; history line has `slot: 2`; log name ends `-s2.log`.
  - with slot 1 picking in the shared coord, slot 2 returns `waiting-pick` and starts no process.
  - prompt for slot 2 lists slot 1's running issue under "taken by other slots"; env has `RUNNER_SLOT_DIR`.
  - pending Jira: with slot 1 holding the list (claimed), slot 2's prompt shows `none` for both label lists and slot 2's end does not remove them.
  - usage limit in slot 1 writes `usage-wait.json`; then a slot 2 pass returns `waiting-usage` and starts nothing.
  - duplicate pick (Review Focus 3): slot 1 running with progress `AHMS-5`; slot 2's fake writes progress `AHMS-5` then hangs; within a poll, slot 2 status is `running` with message containing `AHMS-5` and `slot 1`; the process is still alive (kill it in cleanup).
  - Replace "lock held by a live process gives locked" and "locked pass sets an error status naming the holder" with: "runPass does not create or remove runner.lock" (an existing lock file with another pid is untouched after a pass).
- [ ] **Step 2:** `node --test test/loop.test.js` → new tests FAIL.
- [ ] **Step 3:** Implement. While the run goes, poll the slot's `progress.json` every second: once it names an issue, `coord.endPick(slot)`; if that issue is in `coord.takenIssues(slot)`, set status message `duplicate: <issue> is also held by slot <m>`. On run end always `endPick`, `setRunning(false)`, and `releasePendingJira` if held. Usage wait read/written through `paths.usageWait` (`{resumeAt}`) instead of `status.usageResumeAt`. In `master-prompt.md`: progress and last-result go in `$RUNNER_SLOT_DIR`; `owned.json`, quality log stay in `$RUNNER_STATE_DIR`; re-read `owned.json` immediately before writing it and add only your own record; never pick or resume an issue listed as taken by other slots.
- [ ] **Step 4:** `node --test test/loop.test.js` → PASS.
- [ ] **Step 5:** Commit `AHMS-230: run passes per slot with pick gate and shared usage wait`.

### Task 4: Runner with slot loops

**Files:**
- Modify: `automation/runner.js`
- Test: `automation/test/runner.test.js`

**Interfaces:**
- Consumes: Tasks 1–3.
- Produces: `controller.stopNow()` kills every slot's run; `controller.reset()` throws `Error` with `code = 'BUSY'` when `coord.anyRunning()`, else performs Reset (spec "Reset"); `controller.slotCount() -> number` (current `parallelRuns`). `main()` returns `{server, stop}` as today.

- [ ] **Step 1: Failing tests:**
  - with `parallelRuns: 2` and FAKE `hang` using different `FAKE_ISSUE` per slot (pass `options.envForSlot(slot)`), after Start both slots show `running` in their status files; Stop now records both as `stopped`.
  - Review Focus 1: `parallelRuns: 2`, both hanging; set `parallelRuns: 1` in settings; kill slot 2's run via its handle only after asserting it is still alive 2 s after the change; then slot 2 starts no new run.
  - lock: `runner.lock` holds `process.pid` while running and is gone after `stop()` (replaces the per-pass lock tests).
  - upgrade: old `state/status.json` with a live orphan pid is moved to `slots/1` and blocks all slots until Start (adapt the two orphan tests).
  - reset: `controller.reset()` while a slot runs throws BUSY; when idle, clears slot status error, progress, last-result, `usage-wait.json`, the orphan flag, appends a `reset` history marker for each issue with failures, sets control to `stop`; `owned.json`, `skip.json`, `pending-jira.json`, `needs-human.md`, history run lines unchanged.
- [ ] **Step 2:** `node --test test/runner.test.js` → FAIL.
- [ ] **Step 3:** Implement: at start `migrateSingleSlot`, replace lock file with own pid, orphan check over slots 1..3 (orphan issues into `coord.orphanIssues`); a supervisor loop every second starts slot loops up to `parallelRuns`; a slot loop exits after its pass when its number > `parallelRuns`. Each slot loop is today's loop body with `slot` and `coord`. `markReset` reused for Reset.
- [ ] **Step 4:** `node --test test/runner.test.js` → PASS.
- [ ] **Step 5:** Commit `AHMS-230: run up to three slot loops; add Reset`.

### Task 5: Server API

**Files:**
- Modify: `automation/lib/server.js`
- Test: `automation/test/server.test.js`

**Interfaces:**
- Consumes: `controller.reset()`, `slotPaths`, `coord.globalState` (pass `coord` in `createServer` options).
- Produces: `POST /api/control {command:'reset'}` → 200, or 409 `{error:'a run is going; stop it first'}` when BUSY. `GET /api/status` gains `slots: [{slot, status, progress, activity, logTail}]` for slots 1..`parallelRuns` (plus any higher slot still running); top-level `status` = `globalState(...)` merged with fields of the default slot (lowest running, else 1); top-level `progress`, `activity`, `logTail` mirror the default slot. `newestLogTail`/`readActivity` filter log names ending `-s<n>.log` (old logs without suffix count as slot 1).

- [ ] **Step 1: Failing tests:** reset → 200 and controller called; BUSY → 409 and no files changed (Review Focus 2); status has `slots` of length `parallelRuns` with per-slot progress; slot 2 log tail comes from `-s2.log` only; header state is `error` with `slot 2:` message when slot 2 errors and control is run; `parallelRuns: 4` in POST settings → 400.
- [ ] **Step 2:** `node --test test/server.test.js` → FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** → PASS.
- [ ] **Step 5:** Commit `AHMS-230: status per slot and reset endpoint`.

### Task 6: Control page and monitor

**Files:**
- Modify: `automation/public/index.html`, `automation/public/monitor.html`
- Test: `automation/test/page.test.js`, `automation/test/monitor-page.test.js`, `automation/test/monitor-render.test.js`

**Interfaces:**
- Consumes: `/api/status` shape from Task 5.

- [ ] **Step 1: Failing tests:** control page contains a Reset button that posts `{command:'reset'}` after `confirm(...)` whose text names what is cleared and kept, and is disabled while `status.state === 'running'`; both pages render one card per `slots[]` entry (issue, step x/10, review round, state); clicking a card selects which slot the flow chart, activity and log show (default lowest running slot); monitor has an "Open controls" link to `/control` in its header and still contains no `__TOKEN__` and no POST.
- [ ] **Step 2:** `node --test test/page.test.js test/monitor-page.test.js test/monitor-render.test.js` → FAIL.
- [ ] **Step 3:** Implement; settings form shows `parallelRuns` and `pickTimeoutMin` via the existing `limits` loop.
- [ ] **Step 4:** → PASS; then the whole suite `node --test test/` → PASS.
- [ ] **Step 5:** Commit `AHMS-230: slot cards and Reset on the dashboard`.

### Task 7: Docs

**Files:** `automation/README.md`, `CHANGELOG.md`

- [ ] README: buttons table gains Reset; Limits table gains `parallelRuns`, `pickTimeoutMin`; Where-things-are gains `state/slots/<n>/`, `usage-wait.json`; Known limits: 3 slots use the Claude allowance about 3× faster; one-sentence note that the pick gate makes duplicate picks unlikely, not impossible.
- [ ] CHANGELOG under `[Unreleased]` → Added: `AHMS-230: runner runs up to 3 issues at once and the dashboard has a Reset button, so one slow or blocked issue no longer holds up the rest` with spec link.
- [ ] Commit `AHMS-230: document slots and Reset`.
