# AHMS-230: Runner Reset button and parallel run slots — design

Status: approved · Jira: [AHMS-230](https://zettabv2.atlassian.net/browse/AHMS-230) · Builds on: [AHMS-225 design](2026-12-18-ahms-225-local-runner-dashboard-design.md), AHMS-227 monitor page

## Intent

The runner works one issue at a time. When that issue is slow (long review loop, long build), everything else waits. The user wants up to 3 issues worked at once, so that one slow or blocked issue never holds up the others. They also want to get the runner out of a stuck or error state from the dashboard, without losing any work in progress.

Developer tooling only (`automation/`), not the hospital app.

## Goals

1. **Parallel slots.** One runner process runs 1 to 3 Claude runs at the same time ("slots"). The number is a setting (`parallelRuns`, default 3, max 3) that can be changed on the control page.
2. **No two slots on one issue.** Each slot works a different issue.
3. **One blocked issue blocks only itself.** A slot whose issue needs a human, fails or times out ends that run as today; the other slots keep going, and the free slot picks another issue on its next run.
4. **Reset button.** Clears errors and stuck state and keeps all work (details below).
5. **Dashboard shows every slot**: issue, step, review round and state per slot, on the control page and the monitor.

## Non-goals

- More than 3 slots.
- Per-slot Start/Pause/Stop buttons (the controls act on the whole runner).
- The runner picking issues from Jira itself (needs its own Jira token; rejected, see Approaches).
- Changing the quality flow, the allowlist or the review rules.

## Anti-goals (a failure even if it "works")

- Two slots working the same issue, or overwriting each other's progress or result files.
- Reset deleting a branch, a PR, `owned.json`, run history, the skip list or the needs-human questions and answers.
- Reset while a Claude run is going (it would hide a live run).
- A crash in one slot stopping the other slots or the dashboard.
- The monitor page (`/`) gaining buttons or the control token (AHMS-227 kept it read-only on purpose).

## Approaches considered

| Approach | Trade-off |
|---|---|
| **A. Slots inside one runner (chosen by the user)** | One process, one dashboard, shared skip/owned/history. Needs per-slot state files and a staggered start so picks don't collide. |
| B. Three separate runner processes | Almost no code, but they don't know about each other: same-issue picks, overwritten owned/skip files, three dashboards. Unsafe. |
| C. Runner picks issues itself via Jira REST | Removes pick races fully, but the runner needs a stored Jira API token (a secret to manage). Too much for the gain. |

## Design

### Slots and their state

- `paths(rootDir, slot)` gives per-slot files under `state/slots/<n>/`: `progress.json`, `last-result.json`, `status.json`. Shared files stay where they are: `control.json`, `settings.json`, `skip.json`, `owned.json`, `pending-jira.json`, `history.jsonl`, `quality-log.jsonl`, `needs-human.md`.
- A run gets two folders: `RUNNER_SLOT_DIR` (its own `progress.json` and `last-result.json`) and `RUNNER_STATE_DIR` (shared, for `owned.json` and `quality-log.jsonl`). `master-prompt.md` is updated to say which file is where.
- The usage-limit wait moves from `status.json` to a shared `state/usage-wait.json`, since all slots share one Claude account.
- Log files carry the slot: `state/logs/<time>-s<n>.log`. The activity feed and log tail read the newest log per slot.
- History lines get a `slot` field. The daily run limit counts all slots together.
- The single `runner.lock` stays as "one runner per folder" (see call 2 below); per-slot "is a run going" is held in memory, plus each slot's `status.json` pid for orphan detection at start.

### No two slots on one issue (staggered start)

The runner cannot see Jira, so the Claude run picks the issue. To stop two runs picking the same one:

1. A slot may start only when no other slot is "picking". A slot is picking from its start until its `progress.json` names an issue, or the run ends, or a pick timeout passes (`pickTimeoutMin`, default 10).
2. The prompt lists the issues other slots hold right now ("Issues taken by other slots: AHMS-12, AHMS-40"); the run must not pick or resume those.
3. `master-prompt.md`: write `progress.json` with the issue immediately after choosing it (already a rule), and re-read `owned.json` immediately before writing it, adding only its own record.

### Loop structure

- `runner.js` runs one async loop per slot (1..`parallelRuns`), all sharing control, settings and the pick gate. Each slot loop calls `runPass` with its slot number.
- Lowering `parallelRuns` lets the extra slots finish their current run, then they stop. Raising it starts new slot loops.
- Pause and Stop: every slot finishes its run, then waits/stops. Stop now: kills every slot's run. Usage limit hit by any slot: all slots wait until the reset time (they share one Claude account).
- Global status shown in the header: see call 5 below.

### Reset

- New `POST /api/control {command: "reset"}`, refused with 409 while any slot has a run going.
- Clears: error/usage-wait/orphan state in every `status.json` (state becomes `stopped`), each slot's `progress.json` and `last-result.json`, a stale `runner.lock` (not one held by this process), the in-memory orphan flag, and failure streaks for every issue (a `reset` marker in history, as Retry does today).
- Keeps: branches, PRs, `owned.json`, history, skip list, pending Jira changes, `needs-human.md`, settings, logs.
- Sets control to `stop`; the user presses Start.
- Button on the control page next to Stop now, with a confirm dialog naming what is cleared and kept; disabled while a run is going.

### Dashboard

- **Control page (`/control`):** header buttons Start/Resume, Pause, Stop, Stop now, Reset. The "Now" section shows one card per slot (slot n: issue, step x/10 and name, review round, running time, or "idle"/"picking"). Settings gains `parallelRuns` (1–3) and `pickTimeoutMin`.
- **Monitor (`/`):** stays read-only, no token. Shows the same per-slot cards and gains an "Open controls" button in its header that links to `/control` (today the link is only in the footer).
- `/api/status` gains `slots: [{slot, status, progress}]`; the existing `status` and `progress` fields stay (status = global, progress = first running slot) so nothing that reads them breaks.

### Calls made after the builder check (Claude's calls, open to correction)

1. **Pending Jira label changes go to one run at a time.** When a slot starts, it gets the pending block/unblock list only if no other running slot already holds it; it then holds it until its run ends (cleared as today on success, released for the next slot otherwise). Other slots get "none" for that list, so no label or comment is applied twice.
2. **`runner.lock` is taken once at runner start and held for the life of the process**, not per pass. `runPass` no longer takes it. The lock tests in `test/loop.test.js` are rewritten to test the same guarantee at the new place (a second runner in the same folder is refused, the lock is released on exit), not dropped.
3. **Monitor and control page follow one selected slot** for the flow chart, the activity feed and the log tail. The per-slot cards are clickable; the default is the lowest-numbered running slot (or slot 1). `/api/status` returns `activity` and `logTail` inside each `slots[]` entry; the top-level `activity`/`logTail` stay and mirror the default slot.
4. **Upgrade from single-slot files:** at start, if `state/status.json` or `state/progress.json` (old place) exist and `state/slots/1/` does not, they are moved into `state/slots/1/`. The orphan check then runs per slot. While any orphan run is alive, no slot starts (same as today), and the orphan's issue counts as taken.
5. **Header state precedence:** `running` if any slot runs; else `waiting-usage` if the shared usage wait is active; else the control state (`paused`/`stopped`); else `error` if any slot is in error; else `idle`. Whatever the header shows, a slot in error shows its error on its own card, and the header detail line names it ("slot 2: error ...").

## Constraints

- Node standard library only; no new dependencies.
- Existing tests keep passing; new behaviour is covered by `node:test` tests using `fake-claude.js`.
- Shared files written by the runner use the existing atomic `writeJson`; history stays append-only.

## Risks

- **Pick race through Claude:** the stagger and "taken by others" list make it unlikely, not impossible (a run could ignore the list). The runner also checks: if a slot's `progress.json` names an issue another slot holds, it logs an error in that slot's status (it does not kill the run).
- **`owned.json` written by two runs at once:** small window; re-read-before-write rule keeps it small.
- **Usage:** 3 Opus runs use the allowance about 3 times faster; more usage-limit waits.
- **More rebases/conflicts on `dev`:** handled by each run's existing flow.

## Left to the builder

- Exact card layout and wording on the two pages.
- Internal shape of the slot loop (array of loops vs a scheduler), as long as the behaviour above holds and is tested.
