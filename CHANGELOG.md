# Changelog

All notable changes to this project are recorded here.

## [Unreleased]

### Changed
- `docs/decisions/ADR-0001-stack.md` (proposed): code home is this repo, Spring Boot 4.2.0 (4.1.x is already superseded), package root `com.zettab.ahms`. Dev environment is WSL2. Backend and frontend versions are pinned from Maven Central and npm; a minimal frontend build with these versions passed (TypeScript is pinned to 6.0.3 because `vue-tsc` does not support 7 yet); the backend check project (JDK 21, Maven 3.9.16) passed its 3 tests against a local PostgreSQL 18.7 (Flyway, springdoc, JasperReports); only Testcontainers' container start was not run, because there is no Docker. Spring Boot 4.2.0 and `com.zettab.ahms` were confirmed in AHMS-213 and AHMS-214 (AHMS-22, AHMS-18).
- The Jira key (`AHMS-<n>`) is now the only task number. The `CLAUDE.md` naming examples use the real backend-skeleton issue (`AHMS-77`), so nobody mistakes `AHMS-15` (an epic) for a task.
- `CLAUDE.md` has a new "Naming" section with one format for branches, commits, PR titles and changelog lines, all carrying the Jira key (`AHMS-<n>`), so work can be traced back to its issue.
- `CLAUDE.md` has a new "Jira workflow" section: at the start Claude picks the user's assigned `AHMS` issue and sets it to In Progress; after the PR is merged into `dev` it sets the issue to Done. This keeps Jira in step with the real work.
- `CLAUDE.md` branch rules now say to delete a branch (local and remote) once its PR is merged, to keep the repo tidy.

### Added
- `scripts/adr-0001-backend-check.sh`: one command that builds a throwaway project with the ADR-0001 versions and tests Flyway, springdoc, JasperReports and Testcontainers together, so any member with WSL2 and Docker can prove the backend stack (AHMS-22). The Testcontainers version of its test has not been run yet; the same project passed against a local PostgreSQL 18.7.
- AHMS-51: `SKILLS.md`, an index of the project skills and the installed skill sets, so agents know which skill to load for a task.
- AHMS-51: the `ahms-domain-rules` skill in `.claude/skills/`, so agents load the non-negotiable domain rules (ledger-only stock, idempotent charges, no hard-coded tax or prices, and others) before touching clinical, stock or money code.
- `docs/decisions/code-home.md`: this GitHub repo is the single code home; the old Phase 0 skeleton folder was not found, so `backend/` and `frontend/` start fresh (AHMS-18).
- `docs/README.md` (index of folders, templates and documents still to come) and three templates: ADR, module page and runbook, so every doc starts from the same shape (AHMS-36).
- Repository layout from the plan (`backend/`, `frontend/`, `infra/`, `scripts/`, `docs/` subfolders, `.claude/skills/`), `.editorconfig`, `.gitattributes` (LF line endings), a fuller `.gitignore` for Java, Node and IDE files, and a root `README.md`, so every task lands in one obvious place (AHMS-34).
- `CLAUDE.md` with the project's quality flow, coding rules, security rules, documentation rules and PR review checklist, so every implementation follows the same steps.
- Claude skill sets: `superpowers/` (process skills), `andrej-karpathy-skills/` (coding guidelines) and `graphify/` (codebase knowledge graph), trimmed to the files Claude uses.
- `superpowers/.claude-plugin/plugin.json`, so the Superpowers folder can be installed as a Claude plugin.
- This `CHANGELOG.md`.
- `.gitignore` (ignores `.env`) and `.env.example` listing `JIRA_API_TOKEN` with no value, so the Jira token lives in a local, untracked `.env` and never in git.
- `.github/CODEOWNERS` naming @ramishka-zettab as owner of the whole repo, so merges into `main` can be limited to code owners once the branch rule requires code owner review.
