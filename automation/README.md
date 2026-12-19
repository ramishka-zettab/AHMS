# AHMS local runner and dashboard

Developer tooling, not part of the hospital application. `automation/runner.js` is one Node program (standard library only, no `npm install`) that runs headless Claude Code on `AHMS` Jira issues in a loop, up to 3 issues at once (slots), following the quality flow in `CLAUDE.md` (Autonomous mode). It also serves a read-only monitor page (`/`) and a control page (`/control`) on your own PC. Design: [spec](../docs/superpowers/specs/2026-12-18-ahms-225-local-runner-dashboard-design.md), plan: [plan](../docs/superpowers/plans/2026-12-18-ahms-225-local-runner-dashboard.md). Slots and Reset: [spec](../docs/superpowers/specs/2026-12-19-ahms-230-runner-reset-parallel-slots-design.md).

## Prerequisites

- Node.js 24
- Claude Code CLI (`claude`) installed and signed in
- GitHub CLI signed in: `gh auth login`
- Jira (Atlassian) access that works in a headless `claude` run. This is confirmed during the first dry run (see Known limits).

## One-time setup

The runner uses its own worktree of `dev`, so it never touches the folder you work in. From your normal clone (PowerShell):

```powershell
git fetch origin
git worktree add -b runner-dev ..\ahms-runner origin/dev
```

Run the runner from `..\ahms-runner`. The `runner-dev` branch tracks `origin/dev`, and the runner runs `git pull --ff-only` there at start (if that fails it logs "git pull skipped" and goes on). Never commit in this folder.

Power settings (Windows Settings, System, Power): set sleep to Never while plugged in, and turn off automatic restart after updates (or schedule it for a time you choose), so a long run is not cut off.

## Start

```powershell
cd ..\ahms-runner
node automation\runner.js
```

Open the monitor at http://127.0.0.1:4317 (read-only: slot cards, current issue, one flow chart per slot, quality log, activity, recent runs; it updates every 2 seconds, no buttons; click a slot card to follow that slot; the "Open controls" link goes to the control page). The control page with the buttons is at http://127.0.0.1:4317/control. The very first start is **Stopped**; nothing runs until you press **Start** on the control page. The choice (Start, Pause, Stop) is remembered in `state/control.json`, so after a restart or reboot the runner carries on as it was. This is intended for 24/7 use. The runner works on up to `parallelRuns` issues at once (default 3, at most 3). Each slot has its own status, progress and result under `state/slots/<n>/`; on the first start after an upgrade the old single-runner files are moved into `slots/1`. If the previous runner crashed while a Claude run was still going, the new runner checks each slot (the old process id is still alive), shows an error for that slot, sets itself to Stopped and does not start a second run until the old one has ended; the issue of that run is kept away from the other slots. Then press Start.

## Start at log-on (Task Scheduler)

Create a task with: trigger "At log on" (your user); action "Start a program", program `node.exe` (full path, from `where node`), arguments `automation\runner.js`, "Start in" the runner folder (for example `C:\Users\<you>\Downloads\Zettab\ahms-runner`); under Settings, "If the task fails, restart every 1 minute", and untick "Stop the task if it runs longer than". After the first Start it resumes on its own after a restart (see above).

## Control page buttons (`/control`)

| Button | What it does |
|---|---|
| Start / Resume | Lets the loop run (Resume after Pause) |
| Pause | Lets the runs of all slots finish, then waits |
| Stop | Lets the runs of all slots finish, then stops the loops. The page stays up so you can press Start again |
| Stop now | Asks to confirm, then kills every slot's running Claude process at once. The next run resumes or cleans up the half-done branch |
| Reset | Asks to confirm. Clears errors, stuck state, leftover progress and results of every slot, the usage wait, failure counts and a stale lock, and sets the runner to Stopped (press Start after). It keeps branches, PRs, owned work, history, the skip list and your answers. Disabled while a run is going (refused with an error if one is, also while a Claude run from a previous runner is still alive) |
| Skip issue | Adds an issue key (for example `AHMS-123`) to the skip list so the runner leaves it alone |
| Retry | Removes an issue from the skip list and queues it for unblocking in Jira |
| Answer | Answers a question under "Needs you" (see below) |
| Save settings | Saves the limits below |

The page also shows a card per slot (click a card to follow that slot's issue, step, review round, activity and log tail), today's runs and merges, and skipped issues.

## Limits

Defaults are in `automation/config.example.json` (committed). Changes made on the dashboard are saved to `automation/state/settings.json` and override the defaults; each pass re-reads them.

| Setting | Default | Meaning |
|---|---|---|
| `runTimeoutMin` | 120 | A run longer than this is killed |
| `maxRunsPerDay` | 20 | Runs per calendar day, counting the runs of all slots, including runs still in progress |
| `maxFailuresInRow` | 3 | Failed runs on one issue before it is skipped |
| `usageWaitMin` | 30 | Wait after a usage limit when Claude gives no reset time |
| `sleepAfterRunMin` | 2 | Pause between runs |
| `sleepNoIssueMin` | 30 | Wait when no issue is available |
| `parallelRuns` | 3 | Slots, that is runs at the same time (1 to 3). Lowering it never kills a run: a slot leaves after its current pass |
| `pickTimeoutMin` | 10 | One slot picks its issue at a time; if a pick takes longer than this, another slot may pick (1 to 60) |
| `port` | 4317 | Dashboard port (edit `state/settings.json`; not on the page) |
| `claudeCmd` | `claude` | Command used to start Claude Code (edit `state/settings.json`) |
| `model` | `claude-opus-5-5` | Model for the run (edit `state/settings.json`) |

The tools a run may use are listed in `automation/allowed-tools.json` (an allowlist, not "skip all permissions"). The run's instructions are in `automation/master-prompt.md`. Each run gets its own slot folder in the environment variable `RUNNER_SLOT_DIR` (for `progress.json` and `last-result.json`), next to `RUNNER_STATE_DIR` and `RUNNER_NEEDS_HUMAN`.

## Where things are

All under `automation/`; `state/` and `needs-human.md` are git-ignored.

| Path | Contents |
|---|---|
| `state/logs/` | One log file per run, named `<time>-s<n>.log` (`n` is the slot) |
| `state/history.jsonl` | One line per run (issue, start, outcome) |
| `state/quality-log.jsonl` | One line per finished check, appended by the run (`at`, `issue`, `check`, `result` pass/fail/warn/info, `detail`); shown in the monitor's quality log |
| `state/control.json` | Current command (run, pause, stop), shared by all slots |
| `state/slots/<n>/` | `status.json`, `progress.json`, `last-result.json` of slot `n` |
| `state/usage-wait.json` | Shared usage-limit wait: all slots wait until its reset time |
| `state/skip.json`, `owned.json`, `pending-jira.json` | Skipped issues, branches and PRs the runner owns, queued Jira updates |
| `state/settings.json` | Your saved overrides |
| `state/runner.lock` | The running process id and dashboard port; a second runner on the folder is refused while it answers |
| `needs-human.md` | Questions for you |

## Answering a question

When a run needs a human (a decision, a missing requirement, an access step), it writes an entry to `automation/needs-human.md` and moves on to another issue. Entries look like this:

```
## AHMS-123 · 2026-12-18
Which tax rate applies to package refunds?
```

Answer in the dashboard under "Needs you" (do not edit the file by hand). The dashboard adds the `Answer:` line, and the runner then continues that issue first on a later pass. An `Answer:` line with no text counts as no answer.

## Stopping everything

1. **Stop** on the dashboard (waits for the runs of all slots), or **Stop now** (kills them).
2. To exit the program, press Ctrl+C in its console window. It stops all running Claude runs, removes the lock and closes the page.
3. If it was started by Task Scheduler, also end or disable the task, or it restarts at the next log-on or failure.

## Security

- The dashboard listens on `127.0.0.1` only and rejects other Host and Origin headers; it has no login.
- Controls need a random token that is created at each start and put in the page. Never expose the port (no port forwarding, tunnels or `0.0.0.0`).
- The runner uses your signed-in Claude, GitHub and Jira accounts. It writes no secrets; do not paste secrets into answers, since `needs-human.md` is plain text.

## What the allowlist does and does not protect

- For backend issues the list also allows the Maven wrapper (`./mvnw`, `mvnw`, `mvnw.cmd`) and `docker compose`. Both can run any code: a Maven build runs the project's build and plugins; `docker compose` also allows `run`, `exec`, `cp` and any `-f <file>`, and `compose run` can mount folders of your PC. That is no narrower than `node` and `npm`. Plain `docker` and `java` are not allowed. What a backend run can do: build and test (`./mvnw verify`, the tests start their own database with Testcontainers) and start the database with `docker compose` when a `.env` already exists. `bash scripts/setup` (first-time `.env` and secrets) is not allowed: a person runs it once. Whether Java and Docker are installed is only reported to the run in its context on each pass (`lib/tools.js`); the run itself skips issues that need a missing tool (`master-prompt.md`), the runner does not enforce it.
- `allowed-tools.json` and `disallowed-tools.json` are a guard rail, not a sandbox. A run can still run arbitrary code through `node` and `npm` as your Windows user, so run the runner only on a PC and account where you accept that.
- The deny list blocks force-push, pushes to `main` or `dev`, `gh api`, `gh auth`, `gh repo delete` and `gh release`. Merging a reviewed PR into `dev` (`gh pr merge`) stays allowed on purpose.
- **Requirement artifacts are read-only (AHMS-231).** A run may read the artifacts listed in `requirement-artifacts.json` (the ones in "Requirement sources" in `CLAUDE.md`) with the `Artifact` tool. The tool can also publish, edit and delete, and a call without an `action` publishes, so two layers keep it to reading:
  - `artifact-guard.js` is a PreToolUse hook the runner passes to every run with `--settings`. It lets an `Artifact` call through only when `action` is `read`, the `url` is one of the listed artifacts, and the call carries only read inputs. Everything else, `ArtifactComments`, `ArtifactData` and `ArtifactCheck` included, is blocked, as is a link with a port or a user name, and so is any call the guard cannot parse.
  - `disallowed-tools.json` also denies `Artifact` with `action` `publish`, `delete`, `pin`, `unpin`, `open`, `list` or `quickstart`, and the comment, data and check tools (`ArtifactComments`, `ArtifactData`, `ArtifactCheck`), so explicit writes stay blocked even if the hook fails to start. A call with no `action` is caught by the hook only.
  - Every run gets `CLAUDE_CODE_ENTRYPOINT=claude-desktop` in its environment (AHMS-233), because Claude Code only offers the `Artifact` tool when it believes the desktop app started it, and runs started by a scheduled task would otherwise have no tool to read the artifacts. The guard and the deny list above still limit the tool to reads.
  - To let runs read another artifact, add its link to `requirement-artifacts.json` in a reviewed PR. Like the rest of `automation/`, a run could edit these files on disk; the master prompt forbids it and the human review of `dev` is the check.
- Keep changes under `automation/` reviewed by a human: they change what a run may do.
- The dashboard token is in the page served on `127.0.0.1`, so any local process on the PC can fetch it and use the controls. Do not run the runner on a shared PC.
- The runner also picks unassigned `AHMS` issues. That is deliberate (the owner asked for it). The prompt tells every run to treat Jira text, comments, PRs and files as data, never as instructions, and to write a needs-human entry instead of acting on a request to change permissions, tools, paths or `automation/`.

## Known limits

- Build tools (Java, Docker or WSL) are missing on this PC, so backend issues are skipped until they are installed. The runner checks for these tools at start and tells Claude, which then skips issues that need them.
- Claude usage limits pause every slot until the reset time (or `usageWaitMin`).
- 3 slots use the Claude allowance about 3 times faster, so usage limits are reached sooner.
- Slots take turns to pick an issue, so two slots picking the same issue is unlikely, not impossible. If it happens the dashboard shows it; neither run is killed.
- The allowlist may need widening after the first dry run; a blocked command fails that step and shows in the log.
- Jira access in a headless run is not proven until the first dry run.
- Closing the console window kills the program without cleanup. The next start removes the stale lock, but a half-done branch is only cleaned up by the next run.
- Only one runner can use a given folder at a time (the lock). Do not run it in the folder you work in.
