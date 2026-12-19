# AHMS-92: CI pipeline and PR template

Jira: [AHMS-92](https://zettabv2.atlassian.net/browse/AHMS-92). Source: CLAUDE.md, "Branch and PR rules" and "PR review checklist".

**Goal:** every PR into `dev` or `main` runs the backend and frontend checks on GitHub, and new PRs open with the Evidence / Gaps / Criteria template.

**Done when:** CI passes on a sample PR (this PR is the sample) and the template is in use.

## Decisions

- Two jobs on `ubuntu-latest`, triggered by `pull_request` to `dev` and `main` (and `workflow_dispatch` for a manual rerun):
  - `backend`: JDK 21 (Temurin), Maven cache, `./mvnw -B verify` in `backend/`. Integration tests use Testcontainers; GitHub's Ubuntu runners have Docker, so they run instead of being skipped.
  - `frontend`: Node from `frontend/.nvmrc`, npm cache on `frontend/package-lock.json`, then `npm ci`, `npm run lint`, `npm test`, `npm run build` in `frontend/`.
- Third-party actions are pinned to a full commit SHA with the version in a comment (checkout v7.0.1, setup-java v6.3.0, setup-node v7.2.0). SHAs taken from `git ls-remote --tags`.
- `permissions: contents: read` (least privilege); `concurrency` cancels a superseded run on the same PR.
- No secrets are used. No new runtime dependencies.
- Out of scope: runner tests under `automation/` and `scripts/tests` (not named in the issue); making the checks required on `dev` (step 3 is a repository-settings change the owner must make; recorded as a follow-up, not done by the runner).

## Steps

1. Write `.github/workflows/ci.yml` as above → verify: YAML parses; each command in it was run locally and passed; the PR's checks go green on GitHub.
2. Write `.github/pull_request_template.md`: Jira key field (`AHMS-…` + link), Summary, Evidence / Gaps / Criteria check (as in CLAUDE.md "PR review checklist"), and a Definition of Done checklist (tests first, tests/lint/build run, CHANGELOG entry, docs updated, no hard-coded values or secrets, `/security-review` if sensitive) → verify: file renders as Markdown; the PR body follows it.
3. Remove the now-unneeded `.github/workflows/.gitkeep` → verify: `git status` shows the deletion.
4. Docs: AGENTS.md command table row "Lint and CI checks" and the sentence "the CI command does not yet" updated; README "Tests" says CI runs the same commands on every PR; CHANGELOG `Added` entry → verify: grep finds no stale "does not yet" claim.
5. Step 3 of the issue (required checks) → a Jira comment asking the repository owner to mark `backend` and `frontend` as required on `dev`.

## What changed from the plan

- The first CI run failed in `ChromiumPdfSpikeTest` (AHMS-102). The test found `/usr/bin/google-chrome` on the runner and ran it as the non-root `runner` user, but no PDF arrived within 60 s. Ubuntu 24.04 blocks unprivileged user namespaces through AppArmor, so Chrome's sandbox cannot start. The backend job now runs `sudo sysctl -w kernel.apparmor_restrict_unprivileged_userns=0` before `./mvnw -B verify`. The test itself is unchanged and keeps the sandbox.
