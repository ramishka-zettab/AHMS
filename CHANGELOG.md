# Changelog

All notable changes to this project are recorded here.

## [Unreleased]

### Changed
- `CLAUDE.md` branch rules now say to delete a branch (local and remote) once its PR is merged, to keep the repo tidy.

### Added
- `CLAUDE.md` with the project's quality flow, coding rules, security rules, documentation rules and PR review checklist, so every implementation follows the same steps.
- Claude skill sets: `superpowers/` (process skills), `andrej-karpathy-skills/` (coding guidelines) and `graphify/` (codebase knowledge graph), trimmed to the files Claude uses.
- `superpowers/.claude-plugin/plugin.json`, so the Superpowers folder can be installed as a Claude plugin.
- This `CHANGELOG.md`.
- `.github/CODEOWNERS` naming @ramishka-zettab as owner of the whole repo, so merges into `main` can be limited to code owners once the branch rule requires code owner review.
