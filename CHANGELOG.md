# Changelog

All notable changes to this project are recorded here.

## [Unreleased]

### Fixed
- AHMS-22: ADR-0001 now has options with a reason and a risk for the package root and the dev environment, links from the `docs/README.md` index, and a correct source for the Spring Boot 4.1.3 release date, so the ADR meets its own "every option has a reason and a risk" criterion. Found in the review on PR #7.

### Changed
- `CLAUDE.md` has a new "Autonomous mode" section and matching edits: Claude now picks the next `AHMS` issue itself, merges into `dev` after a clean review-fix loop even for auth, payment and personal-data PRs (after `/security-review`), and no longer stops the whole run to ask. Human-only items and missing requirements go to `automation/needs-human.md` while Claude moves on to another issue. The user's full review of `dev` before `main` is the human check, and merging into `main` stays with the user. `AGENTS.md` is aligned. This lets the work run without waiting for approval between steps.
- `AGENTS.md` ("Never do" list) and `README.md` now match `CLAUDE.md` on merging: Claude may merge into `dev` only after a clean review-fix loop with green CI, never into `main`. The old line said a human always merges, which contradicted the rule merged in the review-fix-loop change.
- `CLAUDE.md` has a new "Model routing" section: analysis, brainstorming and design use Opus 5.5 at medium effort; code, implementation, PR review and review fixes use Sonnet 5.5 at medium effort. This keeps deep thinking on the stronger model and routine work cheaper.
- `CLAUDE.md` has a new "Review-fix loop": Claude reviews a PR in a fresh sub-agent, comments real findings on GitHub, fixes them, and re-reviews (up to 5 rounds). It merges into `dev` only after a clean round with tests, lint, build and CI green. It never merges into `main`, and stops to ask on auth, permissions, payments, upload or personal-data changes. This replaces the old "Claude never merges" rule for `dev`, so reviews no longer wait on manual hand-offs.
- The Jira key (`AHMS-<n>`) is now the only task number. The `CLAUDE.md` naming examples use the real backend-skeleton issue (`AHMS-77`), so nobody mistakes `AHMS-15` (an epic) for a task.
- `CLAUDE.md` has a new "Naming" section with one format for branches, commits, PR titles and changelog lines, all carrying the Jira key (`AHMS-<n>`), so work can be traced back to its issue.
- `CLAUDE.md` has a new "Jira workflow" section: at the start Claude picks the user's assigned `AHMS` issue and sets it to In Progress; after the PR is merged into `dev` it sets the issue to Done. This keeps Jira in step with the real work.
- `CLAUDE.md` branch rules now say to delete a branch (local and remote) once its PR is merged, to keep the repo tidy.

### Added
- AHMS-66: `docs/hospital/hospital-questions.md`, the register of the 48 hospital questions (Q1–Q48) with status, answer, approver and date, the Decision issue and the tasks each answer unblocks, plus how to record an answer, so open answers and their approvals are tracked in one place. Plan: `docs/superpowers/plans/2026-12-18-ahms-66-hospital-questions-register.md`.
- AHMS-102: PDF spike and `docs/decisions/ADR-0003-pdf.md` (proposed): JasperReports 7.0.8 with embedded Noto fonts prints Sinhala and Tamil correctly in the sample page, same as headless Chromium, and the text can be copied back; tests `PdfSpikeTest` and `ChromiumPdfSpikeTest`, fonts and sample report under `backend/src/test/resources/pdf-spike/`, evidence PDFs and images beside the ADR. Not checked by a native reader or on Linux yet. Plan: `docs/superpowers/plans/2026-12-17-ahms-102-pdf-spike.md`.
- AHMS-77: backend skeleton in `backend/` (Spring Boot 4.2.0, Java 21, package `com.zettab.ahms`): profiles `local`/`test`/`staging`/`prod` with the database from the environment only, Flyway baseline `V001__baseline_schemas.sql` (13 module schemas), the `shared/` package (one error shape with trace id, paging DTOs, `Money`, UTC clock), health-only Actuator, OpenAPI for `/api/v1`, a Testcontainers base class that can instead use a native PostgreSQL (`AHMS_TEST_DB_URL`), and `docs/api/conventions.md`, so an empty database migrates on start. Plan: `docs/superpowers/plans/2026-12-17-ahms-77-backend-skeleton.md`.
- AHMS-22: `docs/decisions/ADR-0001-stack.md` (proposed): code home is this repo, Spring Boot 4.2.0, package root `com.zettab.ahms`, dev environment WSL2, all versions pinned. Still open: running the backend check with Docker, and team approval.
- AHMS-22: `scripts/adr-0001-backend-check.sh`: one command that builds a throwaway project with the ADR-0001 versions and tests Flyway, springdoc, JasperReports and Testcontainers together, so any member with WSL2 and Docker can prove the backend stack. The Testcontainers version of its test has not been run yet; the same project passed against a local PostgreSQL 18.7.
- AHMS-39: `AGENTS.md`, a short tool-neutral entry file for any AI coding agent (repo map, commands, never-do list, task and branch naming), so agents other than Claude Code start with the same rules. It links to `CLAUDE.md`, `SKILLS.md` and the domain-rules skill instead of copying them.
- AHMS-88: `infra/docker-compose.yml` (PostgreSQL 18.7 on 127.0.0.1, health check, named volume), a complete `.env.example` (non-secret local defaults committed; `DB_PASSWORD`, `JWT_SECRET`, `STORAGE_*` and `JIRA_API_TOKEN` blank), `scripts/setup` (creates `.env`, generates secrets locally, starts the database) and `scripts/reset-db` (confirmed wipe of the local database), so a clean clone gets a database with one command and no secret enters git. Plan: `docs/superpowers/plans/2026-12-17-ahms-88-compose-env-scripts.md`.
- AHMS-51: `SKILLS.md`, an index of the project skills and the installed skill sets, so agents know which skill to load for a task.
- AHMS-51: the `ahms-domain-rules` skill in `.claude/skills/`, so agents load the non-negotiable domain rules (ledger-only stock, idempotent charges, no hard-coded tax or prices, and others) before touching clinical, stock or money code.
- AHMS-18: `docs/decisions/code-home.md`: this GitHub repo is the single code home; the old Phase 0 skeleton folder was not found, so `backend/` and `frontend/` start fresh.
- `docs/README.md` (index of folders, templates and documents still to come) and three templates: ADR, module page and runbook, so every doc starts from the same shape (AHMS-36).
- Repository layout from the plan (`backend/`, `frontend/`, `infra/`, `scripts/`, `docs/` subfolders, `.claude/skills/`), `.editorconfig`, `.gitattributes` (LF line endings), a fuller `.gitignore` for Java, Node and IDE files, and a root `README.md`, so every task lands in one obvious place (AHMS-34).
- `CLAUDE.md` with the project's quality flow, coding rules, security rules, documentation rules and PR review checklist, so every implementation follows the same steps.
- Claude skill sets: `superpowers/` (process skills), `andrej-karpathy-skills/` (coding guidelines) and `graphify/` (codebase knowledge graph), trimmed to the files Claude uses.
- `superpowers/.claude-plugin/plugin.json`, so the Superpowers folder can be installed as a Claude plugin.
- This `CHANGELOG.md`.
- `.gitignore` (ignores `.env`) and `.env.example` listing `JIRA_API_TOKEN` with no value, so the Jira token lives in a local, untracked `.env` and never in git.
- `.github/CODEOWNERS` naming @ramishka-zettab as owner of the whole repo, so merges into `main` can be limited to code owners once the branch rule requires code owner review.
