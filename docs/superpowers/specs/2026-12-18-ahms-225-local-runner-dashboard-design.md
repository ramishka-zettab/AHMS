# AHMS-225: Local 24/7 dev runner and control dashboard — design

Status: draft for approval · Jira: [AHMS-225](https://zettabv2.atlassian.net/browse/AHMS-225) · Rules it runs: `CLAUDE.md`, "Autonomous mode" (PR #22)

## Intent

The user wants the AHMS work to keep moving without them: issue after issue, day and night, on their own Windows PC, following the CLAUDE.md quality flow. They do not want to approve each step. They review `dev` as a whole at the end and merge it into `main` themselves. They want to see what is happening and be able to start, pause and stop it from a simple page.

This is developer tooling, not part of the hospital app.

## Goals

1. One Node program that runs Claude Code headless, one AHMS issue per run, in a loop.
2. A dashboard on `127.0.0.1` showing what it is doing, with Start, Pause, Resume, Stop, Stop now, Skip issue and Retry issue.
3. Questions for the user collect in `automation/needs-human.md` without stopping the loop.
4. Safe limits: never two runs at once, a time limit per run, a cap on runs per day, waiting out Claude usage limits, and giving up on an issue after 3 failed runs.

## Non-goals

- Cloud scheduling, phone or remote access, multi-user use.
- Running several issues in parallel.
- Any change to the hospital app code as part of this issue.
- Merging into `main`.

## Anti-goals (a failure even if it "works")

- The dashboard can be reached from another machine, or a web page in the browser can press its buttons.
- The runner touches an issue assigned to someone else.
- A run fails and nobody can see why (silent failure).
- It hides a skipped check or reports "done" without evidence (CLAUDE.md, Verification).
- It stops the whole loop because one issue needs a human.

## Constraints

- Windows 11, PowerShell 5.1, Node.js installed, Claude Code CLI 2.1.352, GitHub CLI signed in.
- **No new dependencies.** Node standard library only (`http`, `child_process`, `fs`, `node:test`). No npm packages.
- This PC has no WSL2 distribution, no Java and no Docker today, so backend issues cannot be built or tested here yet (see Prerequisites).
- Requirements come from the **Jira issue description** (user's decision). It has Steps with "→ verify" checks, "Done when", "Depends on", a Source line, and links to the reference artifacts ([PLAN], V10, V9). When sources disagree, the plan and the hospital's Q-answers win over the prototypes.

## Approaches considered

| Approach | Trade-off |
|---|---|
| A. PowerShell runner + separate Node dashboard | Native to Windows, but two programs in two languages talking through files |
| **B. One Node program (chosen by the user)** | One process runs the loop, serves the dashboard and handles buttons directly; Stop now kills the child process. Crash takes the dashboard down until Task Scheduler restarts it; state is on disk, so nothing is lost |
| C. Same as B in Python | No gain; adds a third language to the repo |

## Decisions made with the user

- Requirements: Jira issue description.
- Issue pool: issues assigned to the user **and unassigned** `AHMS` issues. On start, the run assigns the issue to the user. Issues assigned to anyone else are never touched.
- One Node program (approach B).
- Issues already In Progress that the runner did not start are skipped (left to the user).
- Merges into `dev` follow CLAUDE.md "Autonomous mode"; `main` is the user's.

## Design

### Layout

```
automation/
  runner.js            entry point: loop + dashboard server
  lib/                 small modules (control, status, lock, claude-run, server)
  public/index.html    dashboard page (plain HTML/JS, no framework)
  master-prompt.md     instructions each run follows
  config.example.json  default limits (committed)
  test/                node:test tests, with a fake `claude` for tests
  README.md            how to start, stop, and set up Task Scheduler
  state/               runtime only, git-ignored
    control.json  status.json  progress.json  settings.json  runner.lock
    history.jsonl  logs/<timestamp>-<issue>.log
automation/needs-human.md   git-ignored (path fixed by CLAUDE.md)
```

The runner runs from its own worktree of `dev` (see "Which copy of the runner runs" below). Each run works in its **own git worktree** cut from `origin/dev` (for example `../ahms-runs/AHMS-<n>`), so the user's checkout and branch are never touched. The worktree is removed after the PR is merged or the issue is marked blocked.

### One pass of the loop

1. Read `control.json`. `stop` → exit. `pause` → wait and re-check every few seconds. `run` → continue.
2. Check limits: runs today below the cap; not inside a usage-limit wait.
3. Take `runner.lock` (with the process id; a lock whose process is dead is treated as stale and removed).
4. Start `claude -p` with `master-prompt.md`, the model, the allowlist (below) and the facts the run needs: which build tools exist on this PC, which issues to skip (from Skip/Retry buttons and from the 3-failure rule).
5. Stream its output to `logs/`. Kill it if it passes the per-run time limit.
6. On exit: record a line in `history.jsonl` (issue, result, duration, exit reason), update failure counts, release the lock.
7. Sleep (short after work done, longer when no issue was available), then repeat.

### What each run does (master prompt)

1. Read and follow `CLAUDE.md`.
2. Resume first: if a branch or PR of the runner's own exists for an issue, finish that.
3. Otherwise pick an issue: assigned to the user or unassigned, not Done, ordered by sprint label (S0 first), then priority, then oldest. Skip it if any **Depends on** issue is not Done, it has a `needs-Q…` label, its "Done when" needs a person (for example a team approval), it needs build tools this PC lacks, or it is on the skip list.
4. Assign it to the user, move it to In Progress, and run the full quality flow on it, ending with merge into `dev`, Jira Done and branch deletion.
5. Write progress to `state/progress.json` at each step (issue key, step 1–10, review round, last test result) so the dashboard can show it.
6. Anything that needs the user goes to `automation/needs-human.md` (issue key, question, date), and the issue gets a Jira comment and is left blocked. Then end the run.
7. At the end, write a one-paragraph summary to the run log.

One issue per run keeps each Claude session short and its context clean.

### Models

Per CLAUDE.md model routing: the run itself uses **Opus 5.5** (it reads the issue, plans and orchestrates); implementation and review sub-agents use **Sonnet 5.5**, as the run sets on each sub-agent. The model is a setting.

### Permissions

The run uses an **allowlist**, not "skip all permissions": file edits inside the run's worktree, `git`, `gh`, the repo's build and test commands, `node`/`npm` for the frontend, and the Jira tools. A command outside the list fails that step, which is logged and shown on the dashboard, so the list can be widened on purpose. The list lives in a committed file next to the runner.

### Limits (defaults in `config.example.json`, changeable on the dashboard)

| Limit | Default |
|---|---|
| Time per run | 120 minutes |
| Runs per day | 20 |
| Failed runs before an issue is marked blocked | 3 |
| Wait after a usage-limit message | until the reset time Claude reports, else 30 minutes |
| Sleep between runs / when no issue is available | 2 minutes / 30 minutes |

### Buttons

| Button | Effect |
|---|---|
| Start / Resume | `control.json` → `run` |
| Pause | finish the current run, then wait |
| Stop | finish the current run, then exit the loop (server stays up so it can be started again) |
| Stop now | kill the running Claude process tree, then stop. The next run resumes or cleans up the half-done branch (resume-first rule) |
| Skip issue / Retry issue | add to or remove from the skip list |
| Answer | write the user's answer under a question in `needs-human.md`; the next run reads it |

### Dashboard

A single page that polls a JSON endpoint every few seconds and shows: state (running / paused / stopped / waiting for usage limit / error), current issue, step and review round, last test result, today's runs and merges, the `needs-human.md` questions with an answer box, blocked issues with reasons, and the live log tail.

```
 AHMS runner          ● RUNNING   [Pause] [Stop] [Stop now]
 Current: AHMS-150  step 5/10 (implement)  review round –   12 min
 Today:   4 runs · 3 merged into dev · 1 blocked · limit 20
 Needs you (2):  AHMS-44  "Which tax code for ...?"  [answer]
 Log ▸ ...
```

**Security:** the server listens on `127.0.0.1` only. Button requests must carry a random token generated at startup and embedded in the page, and the server rejects requests whose `Host` or `Origin` is not the local address, so another web page cannot press the buttons. No secrets are shown or logged.

### Starting at login

`automation/README.md` gives the user the steps: turn off sleep and automatic restart, sign in once to Claude, GitHub and Jira, and create a Task Scheduler task that starts `node automation/runner.js` at log-on and restarts it on failure. The user does these steps.

### Runner's own work, blocked issues, failures (calls made by Claude after the builder check)

- **Ownership marker.** Every branch the runner creates is recorded in `state/owned.json` (issue key, branch, PR number), and its PRs carry the GitHub label `runner`. "Resume first" only resumes items in that record. Anything else (branches or PRs the user made by hand) is never resumed, merged or deleted by the runner.
- **Issues already In Progress** that are not in `state/owned.json` are skipped: they are being worked on by hand (user's decision). Only To Do issues are started fresh.
- **Blocked.** Jira has no Blocked status, so blocked = the Jira label `runner-blocked` plus a comment saying why. The Claude run sets it (the Node program has no Jira access). Issues with that label are skipped. When the 3-failure rule triggers, the runner puts the issue on its local skip list and tells the next run to add the label and comment. **Retry** removes the issue from the local skip list and tells the next run to remove the label. An **Answer** in `needs-human.md` does the same for that issue. The dashboard's blocked list comes from local state (skip list and `needs-human.md`), not from Jira.
- **What counts as a failure (3 in a row).** A run on an issue that ends without a merge into `dev` and without writing to `needs-human.md` (crash, time limit, review round limit). A run that stops for a usage limit, Stop now, Stop or Pause is not a failure. A run that picked no issue is not counted. Writing to `needs-human.md` is not a failure; the issue is blocked until answered. A success resets the count.
- **Which copy of the runner runs.** The runner runs from its own worktree of `dev` (`../ahms-runner`), not the user's checkout, and runs `git pull` there only when the runner process starts. So runner changes merged by earlier runs take effect on the next restart, never during a run. The user's checkout can stay on any branch.
- **Dry run timing.** The dry run (acceptance criterion 8) happens **before** this PR merges, from the feature branch, because CLAUDE.md requires criteria to be met before merging. Its result goes in the PR as evidence. Then the review-fix loop, merge into `dev`, and Jira Done.

## Prerequisites outside this issue

- **Build tools on this PC.** WSL2 with a Linux distribution, Java 21 and Docker are missing, so backend issues are skipped until they are set up. That setup is a separate step for the user; the runner reports which tools it found.
- **Jira access in headless runs.** The Atlassian connector works in the desktop app; whether `claude -p` sees it is checked in the dry run. If it does not, the CLI gets its own Atlassian MCP sign-in.

## Acceptance criteria

1. Start, Pause, Resume, Stop and Stop now each work, including during a run (tests with a fake `claude`).
2. Never two runs at once, including after a crash (stale-lock test).
3. A run past its time limit is killed and recorded.
4. A usage-limit message makes the loop wait, then continue (test).
5. An issue that fails 3 runs is marked blocked and skipped (test).
6. The dashboard answers only on `127.0.0.1` and rejects button requests without the token or with a foreign `Origin` (tests).
7. `needs-human.md` gets the question and the loop continues with another issue.
8. Dry run: one small real issue goes through the full flow to a merge into `dev`, watched by the user.
9. `CHANGELOG.md`, `README.md` (a line pointing to `automation/README.md`) and `AGENTS.md` updated.

## Left to the builder

- Module boundaries inside `lib/`, file formats of the state files, and how progress is parsed.
- How the fake `claude` used in tests behaves.
- Exact allowlist entries, found and tightened during the dry run.
- Exact wording of the master prompt.
