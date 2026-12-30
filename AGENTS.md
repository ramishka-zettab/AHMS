# AGENTS.md: instructions for AI coding agents

For any agent (Claude Code, Codex, Copilot and others). This file is the short entry point. The full working flow is in [CLAUDE.md](CLAUDE.md), and the project skills are indexed in [SKILLS.md](SKILLS.md). Read both before changing anything.

## What this is

- **AHMS** is one web application for a single-branch Ayurvedic hospital in Sri Lanka: OPD, inpatients, Panchakarma therapy, pharmacy, two stores and billing.
- Staff roles share one patient record. Screens and printed documents are in English, Sinhala and Tamil.
- Hosted on a cloud server. Every hospital computer keeps working offline and uploads its queued changes later.
- **The software records what clinicians decide.** It never diagnoses, prescribes, or invents a clinical threshold, tax rate or charging policy.
- Requirements: the Jira issue, the hospital questions register and four claude.ai artifacts (system plan, prototype plan, prototypes v10 and v9). Links, what each holds and which wins in a conflict are in "Requirement sources" in [CLAUDE.md](CLAUDE.md).
- Stack, as proposed in the README prerequisites and to be recorded in ADR-0001 (AHMS-22): Java 21 and Spring Boot, PostgreSQL, Flyway, Vue 3 with TypeScript and Vuetify. Until that ADR is accepted, ask before choosing a technology or adding a dependency.

## Repo map

| Path | Contents |
|------|----------|
| `backend/` | Spring Boot modular monolith (empty until AHMS-77) |
| `frontend/` | Vue 3 + TypeScript + Vuetify: app shell, three languages, HTTP client with token refresh, sign-in, idle lock, permission-driven menu and route guard (AHMS-83, AHMS-153) |
| `infra/` | Docker Compose, reverse proxy, backups |
| `scripts/` | Developer helper scripts |
| `docs/` | All lasting documentation; index in [docs/README.md](docs/README.md) |
| `docs/superpowers/specs/`, `docs/superpowers/plans/` | Specs and plans written **before** a change |
| `.claude/skills/` | Project skills, indexed in [SKILLS.md](SKILLS.md) |

## Commands

Commands that exist today:

```bash
git fetch origin
git switch -c feature/AHMS-<n>-<short-kebab-name> origin/dev   # start a task
git status
scripts/setup          # create .env, generate local secrets, start the database and file storage
scripts/reset-db       # wipe and recreate the local database and stored documents (asks first)
bash scripts/tests/test-dev-scripts.sh   # test both scripts with a stub Docker
node automation/runner.js                # local issue runner and dashboard (http://127.0.0.1:4317), see automation/README.md
node --test "automation/test/*.test.js" # runner tests (a bare directory path does not work on Node 24)
```

The scripts are Bash and need Docker Compose v2.1+ and `openssl`. On Windows, use WSL2 on a native Linux path, not `/mnt/c` (see Prerequisites in [README.md](README.md)).

The commands below exist, and CI runs the backend and frontend ones on every pull request. Each appears with its task. When a task makes a command real, update this table and the matching section of [README.md](README.md) in the same PR, and run the command before you list it.

| Need | Command | Available after |
|------|---------|-----------------|
| Run the backend | `cd backend && ./mvnw spring-boot:run` | AHMS-77 |
| Backend tests | `cd backend && ./mvnw verify` | AHMS-77 |
| Run the frontend | `cd frontend && npm ci && npm run dev` | AHMS-83 |
| Frontend tests | `cd frontend && npm test` | AHMS-83 |
| Frontend lint | `cd frontend && npm run lint` | AHMS-83 |
| Frontend type-check and build | `cd frontend && npm run build` | AHMS-83 |
| CI (every PR into `dev` and `main`) | `.github/workflows/ci.yml` runs the backend tests and the frontend lint, tests and build above | AHMS-92 |

[README.md](README.md) has the quick start. `scripts/setup` creates `.env` from `.env.example`; never commit `.env`.

## Domain rules

Load the `ahms-domain-rules` skill ([.claude/skills/ahms-domain-rules/SKILL.md](.claude/skills/ahms-domain-rules/SKILL.md)) **before** any change that touches patients, clinical data, stock, money, beds or packages. It holds the rules, what enforces each, and the red flags. The list below is a short summary of the red lines; if it and the skill ever differ, the skill wins.

## Never do (summary; the skill is authoritative)

- Invent a clinical rule, tax rate, price, limit or threshold, or put one in code. Prices, taxes and limits are settings in the database.
- Edit or delete anything financial, a stock quantity, or an audit record. Corrections are new reversing rows.
- Skip authorisation, data-scope filtering or the audit call on an endpoint, even when the UI hides it.
- Edit a Flyway migration that has been applied. Add a new one.
- Commit secrets, `.env`, or real patient data. Test data is synthetic.
- Add a dependency without asking, pinning its version, and naming it in the PR.
- Push to `main` or `dev`, or force-push. Never merge into `main`: a human does, after 1 approval. Merging into `dev` is allowed only after the review-fix loop in CLAUDE.md ends clean with green CI. If the PR touches auth, permissions, payments, file upload or personal data, run `/security-review` first and fix its real findings; the user's review of `dev` before `main` is the human check. See "Autonomous mode" in CLAUDE.md.
- Claim something works without running the check and reading its output.

## Picking and naming a task

1. Work only on Jira project `AHMS` (`zettabv2.atlassian.net`). If several issues are open, take the highest priority one, or the one the user names (see "Autonomous mode" in CLAUDE.md).
2. Branch from `dev`: `feature/AHMS-<n>-<short-kebab-name>` or `fix/AHMS-<n>-...`.
3. Commit: `AHMS-<n>: <imperative summary>`. PR title: `AHMS-<n>: <what changed>`, opened into `dev`.
4. Add a `CHANGELOG.md` entry under `## [Unreleased]` in the same branch, and update any doc the change makes wrong.

The quality flow (understand, clarify, branch, plan, test first, verify, document, review, finish), the PR review checklist (Evidence, Gaps, Criteria check) and the security rules are in [CLAUDE.md](CLAUDE.md).

## Skills

[SKILLS.md](SKILLS.md) lists the project skills and when to load each, plus the installed sets (superpowers, karpathy-guidelines, graphify).
