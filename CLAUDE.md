# CLAUDE.md — AHMS (AH Management System)

Every implementation in this repo follows the quality flow below. It combines three skill sets:

- **superpowers**: process skills (brainstorm → plan → TDD → review → verify → finish)
- **andrej-karpathy-skills**: coding discipline (think first, simplicity, surgical changes, verifiable goals)
- **graphify**: codebase understanding (knowledge graph of the code, for context before changing it)

For trivial changes (a typo, a one-line config), skip straight to steps 5, 7 and 8.

## Tech stack

> TODO: fill in language, framework, database, folder layout, and the exact build / test / lint / run commands.
> Until this is filled in, ask before choosing a technology or adding a dependency.

## Quality flow

| # | Step | Skill | Done when |
|---|------|-------|-----------|
| 1 | **Understand the code** | `/graphify` (query the graph if `graphify-out/` exists) | You can name the files and modules the change touches |
| 2 | **Clarify the idea** | `superpowers:brainstorming` | Requirements, edge cases and the approach are agreed with the user |
| 3 | **Branch** | `superpowers:using-git-worktrees` | Work happens on a `feature/*` or `fix/*` branch cut from `dev`, never on `main` or `dev` directly |
| 4 | **Plan** | `superpowers:writing-plans` | A step-by-step plan exists, each step with a check (`step → verify: check`) |
| 5 | **Implement with tests** | `superpowers:test-driven-development` + `karpathy-guidelines` | Failing test first, then minimum code to pass. Every changed line traces to the request |
| 6 | **Debug (if something breaks)** | `superpowers:systematic-debugging` | The root cause is found and proven before any fix |
| 7 | **Verify** | `superpowers:verification-before-completion` | Tests, lint and build were actually run and their output read. No "should work" |
| 8 | **Document** | (see [Documentation](#documentation)) | `CHANGELOG.md` has an entry and affected docs are updated, in the same branch as the code |
| 9 | **Review** | `superpowers:requesting-code-review`, then `superpowers:receiving-code-review` | Run the [Review-fix loop](#review-fix-loop): the last review round finds no real findings |
| 10 | **Finish** | `superpowers:finishing-a-development-branch` | PR opened into `dev`. After a clean review, Claude merges it into `dev` under the [merge conditions](#review-fix-loop). Never into `main` |

For larger plans with independent tasks, step 5 can run through `superpowers:subagent-driven-development` or `superpowers:executing-plans`.

## Jira workflow

Jira site `zettabv2.atlassian.net`, project **`AHMS`** (statuses: To Do → In Progress → Done). Only work on `AHMS` issues; the same user may also have issues in other projects (e.g. `WFM`), which are ignored here.

1. **Start of work:** look up the user's open `AHMS` issues (`project = AHMS AND assignee = currentUser() AND statusCategory != Done`). If there are several, list them and let the user choose; never guess. Move the chosen issue to **In Progress**.
2. **Branch name** carries the issue key, e.g. `feature/AHMS-12-short-name`; PR title and commits start with the key.
3. **Done:** move the issue to **Done** only after its PR is **merged into `dev`**, checked on GitHub. Not when the PR is opened or approved. Claude may merge PRs into `dev` after a clean review (see [Review-fix loop](#review-fix-loop)); a human merges into `main`.
4. If the Jira status and the real state disagree (issue not assigned, transition not available, PR not merged), say so and ask. Do not force it.
5. Status changes are done through the Atlassian connector, using the transitions Jira reports for the issue. No Jira token is written to code, logs or docs.

## Naming

| Item | Format | Example |
|------|--------|---------|
| Branch | `feature/AHMS-<n>-<short-kebab-description>` or `fix/AHMS-<n>-<short-kebab-description>`, always cut from `dev` | `feature/AHMS-77-backend-skeleton` |
| Commit | `AHMS-<n>: <imperative summary>`, about 72 characters or less | `AHMS-77: add Flyway baseline migration` |
| PR title | `AHMS-<n>: <what changed>` | `AHMS-77: Backend skeleton with Flyway baseline` |
| PR description | Evidence / Gaps / Criteria check ([PR review checklist](#pr-review-checklist)) plus the Jira link | |
| CHANGELOG line | Plain language, what changed and why, with the key | `AHMS-77: backend skeleton, so an empty database migrates on start` |

- Branch names: lowercase and hyphens only; no spaces, personal names or vague words like `update` or `changes`.
- Commit messages say what changed, never "fix stuff" or "wip".
- Work with no Jira issue gets an issue first. Small process-only changes may use a `chore/<description>` branch and a commit without a key.

## Coding rules (karpathy-guidelines)

1. **Think before coding:** state assumptions; if unclear, ask instead of guessing.
2. **Simplicity first:** no features, abstractions or config that weren't asked for.
3. **Surgical changes:** don't touch, reformat or refactor unrelated code; match existing style.
4. **Goal-driven:** turn every task into a check that can pass or fail, and loop until it passes.

## No hard-coding

- **Business data and anything an admin may change** (roles, statuses, categories, prices, settings): stored in the database, read at runtime.
- **Environment values** (URLs, ports, feature flags, API endpoints): env / config files, with a committed `.env.example` that has no real values.
- **True constants** (math, protocol values): named constants in code, never magic numbers or strings inline.
- **Secrets** (passwords, keys, tokens): never in code, config committed to git, logs, or docs.

## Security

- Parameterized queries / ORM only; never build SQL from strings.
- Validate and sanitize all input at the boundary; check authorization on every endpoint, not only in the UI.
- No secrets or personal data in logs, error messages, URLs, or test fixtures.
- New dependencies: well-maintained, pinned versions, and mentioned in the PR.
- Run `/security-review` on changes that touch auth, permissions, payments, file upload, or personal data.

## AI working rules

- **Verification:** never claim "done", "fixed" or "passing" without running the check and reading its output. Show the evidence.
- **Maker-Checker:** code Claude writes is reviewed by a separate review pass (step 9), run by a fresh sub-agent that did not write the fix. Nobody approves their own PR.
- **Human in charge:** Claude proposes; the user decides. Ask before anything destructive or hard to reverse (deleting data, migrations on shared databases, force-push, merging into `main`, deploying). The one standing exception is the merge of a cleanly reviewed PR into `dev`, as set out in the [Review-fix loop](#review-fix-loop).
- **Honest reporting:** if a step was skipped or a test fails, say so plainly.

## Documentation

Superpowers writes the *before* docs: specs to `docs/superpowers/specs/` and plans to `docs/superpowers/plans/`. Every change must also leave an *after* record, in the same branch as the code:

1. **`CHANGELOG.md`** (repo root): add an entry under `## [Unreleased]` using the sections Added / Changed / Fixed / Removed. One line per change, in plain language, saying what changed and why, plus a link to the spec or plan if one exists.
2. **Affected docs:** update any doc whose content the change makes wrong (`README.md`, setup steps, API docs, database schema docs, env variables in `.env.example`).
3. **If the work differed from the plan:** add a short "What changed from the plan" note at the end of the plan file.

Keep docs short and factual: what was done, why, and how to use it. No duplicate copies of the code.

## Branch and PR rules (GitHub rulesets)

- `main` and `dev` cannot be deleted or force-pushed, and history must be linear (squash or rebase merges).
- `dev`: changes arrive only through a PR.
- `main`: changes arrive only through a PR from `dev`, with at least 1 approval.
- Flow: `feature/*` → PR → `dev` → PR (reviewed) → `main`.
- Claude opens PRs and may merge them into `dev` only after the [Review-fix loop](#review-fix-loop) ends clean. Claude never merges into `main` and never pushes directly to `main` or `dev`.
- After a PR is merged, delete its source branch (local and remote). Never delete `main` or `dev`, and never delete a branch whose PR is still open or that has unmerged commits.

## PR review checklist

Every PR review (by Claude or a human) answers these three headings:

1. **Evidence:** what proves it works? Test names and results, build/lint output, screenshots for UI changes. "Looks right" is not evidence.
2. **Gaps:** what is missing, untested, or risky? Edge cases, error handling, security (see [Security](#security)), hard-coded values (see [No hard-coding](#no-hard-coding)), missing docs or changelog entry.
3. **Criteria check:** each acceptance criterion from the spec or plan, marked met / not met, with where it is met.

A PR with an unresolved Gap or an unmet Criterion is not approved.

## Model routing

| Kind of work | Model | Effort |
|---|---|---|
| Analysis, deep investigation, brainstorming, thinking: clarifying requirements, design and ADR decisions, root-cause debugging, planning | Opus 5.5 | Medium |
| Code and implementation: tests, code, edits, builds, docs and changelog | Sonnet 5.5 | Medium |
| PR review and review fixes (the [Review-fix loop](#review-fix-loop)) | Sonnet 5.5 | Medium |

- Claude sets the model and effort on each sub-agent it starts, following this table.
- A task that mixes both is split: brainstorm and plan on Opus, implementation on Sonnet.
- Claude cannot switch the main session's model. When the work changes type, it tells the user which model fits, and the user switches with `/model`.

## Review-fix loop

Applies to every PR into `dev`. Claude runs it without stopping to ask the user between rounds.

1. **Review** the PR with the [PR review checklist](#pr-review-checklist), in a fresh sub-agent (not the one that wrote the code).
2. **Real findings only:** a real finding is a defect, unmet criterion, security issue, hard-coded value, or missing test/doc/changelog that can be shown from the code or output. Style nits and guesses are not findings.
3. **Comment:** post each real finding as a comment on the GitHub PR (file, line, what is wrong, why).
4. **Fix** every real finding on the PR branch (tests first where the fix changes behaviour), run tests, lint and build, push, then comment on the PR what was fixed and in which commit. A finding that is not fixed gets a comment giving the reason.
5. **Repeat** from step 1 on the new state of the PR. Keep looping until a round finds no real findings.
6. **Round limit:** at most 5 rounds. If real findings remain after round 5, stop and report to the user.
7. **Merge into `dev`** only when all of these hold: the last round found no real findings; tests, lint and build were run and their output read; CI checks are green; the PR is not blocked by branch protection. Use a squash or rebase merge. Then follow the Jira and branch-deletion rules.

**Stop and ask the user** (do not auto-merge) when the PR touches auth, permissions, payments, file upload or personal data (run `/security-review` first), or when a fix would change scope beyond the request.

Never merge into `main`: that needs a human and at least 1 approval.
