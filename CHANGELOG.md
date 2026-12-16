# Changelog

All notable changes to this project are recorded here.

## [Unreleased]

### Changed
- `docs/decisions/ADR-0001-stack.md` (proposed): code home is this repo, Spring Boot 4.2.0 (4.1.x is already superseded), package root `com.zettab.ahms`. Dev environment is WSL2. Backend and frontend versions are pinned from Maven Central and npm; the minimal builds are still to be run before approval (AHMS-22, AHMS-18).
- The Jira key (`AHMS-<n>`) is now the only task number. The `CLAUDE.md` naming examples use the real backend-skeleton issue (`AHMS-77`), so nobody mistakes `AHMS-15` (an epic) for a task.
- `CLAUDE.md` has a new "Naming" section with one format for branches, commits, PR titles and changelog lines, all carrying the Jira key (`AHMS-<n>`), so work can be traced back to its issue.
- `CLAUDE.md` has a new "Jira workflow" section: at the start Claude picks the user's assigned `AHMS` issue and sets it to In Progress; after the PR is merged into `dev` it sets the issue to Done. This keeps Jira in step with the real work.
- `CLAUDE.md` branch rules now say to delete a branch (local and remote) once its PR is merged, to keep the repo tidy.

### Added
- `CLAUDE.md` with the project's quality flow, coding rules, security rules, documentation rules and PR review checklist, so every implementation follows the same steps.
- Claude skill sets: `superpowers/` (process skills), `andrej-karpathy-skills/` (coding guidelines) and `graphify/` (codebase knowledge graph), trimmed to the files Claude uses.
- `superpowers/.claude-plugin/plugin.json`, so the Superpowers folder can be installed as a Claude plugin.
- This `CHANGELOG.md`.
- `.gitignore` (ignores `.env`) and `.env.example` listing `JIRA_API_TOKEN` with no value, so the Jira token lives in a local, untracked `.env` and never in git.
- `.github/CODEOWNERS` naming @ramishka-zettab as owner of the whole repo, so merges into `main` can be limited to code owners once the branch rule requires code owner review.
