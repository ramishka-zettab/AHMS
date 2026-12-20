# AHMS-113: Fill the CLAUDE.md "Tech stack" section; Sprint 0 exit review

Jira: https://zettabv2.atlassian.net/browse/AHMS-113 (Sprint 0, M00; depends on AHMS-22, AHMS-77, AHMS-83, AHMS-88, AHMS-92, AHMS-98, AHMS-102, all Done)

## Goal

CLAUDE.md lists the real stack, folder layout and the exact build/test/lint/run commands, so agents stop asking before every technology choice that is already made. The Sprint 0 exit check is run on a fresh clone and its output is recorded.

## Sources

- The Jira issue (steps, Done when).
- The M00 epic AHMS-1, "Exit check": *a clean clone builds both apps and prints a Sinhala/Tamil PDF. Docs, skills and the decisions register exist.* (plan.md §6 is not in the repo; the epic carries the same check from plan.md §5.1.)
- ADR-0001 (stack and pinned versions), `README.md`, `backend/pom.xml`, `frontend/package.json`, `.github/workflows/ci.yml`.
- [PLAN] artifact: read; it has the stack but no exit checklist and no commands. [V10] and [V9] were not needed (no screens).

## Assumptions

- The Tech stack section describes what is built and pinned, and points to ADR-0001 for the full version table instead of copying it. ADR-0001 is still Proposed; the section says so.
- "Prints a Sinhala/Tamil PDF" is proved by the AHMS-102 spike tests (`PdfSpikeTest`, `ChromiumPdfSpikeTest`) passing in `./mvnw verify` and writing a PDF, not by a human reading the glyphs (that is the open native-reader check, AHMS-224).
- The rule "ask before choosing a technology or adding a dependency" is kept for anything not already in the stack (CLAUDE.md "Security" already asks to name new dependencies in the PR).

## Steps

1. Fresh clone of `origin/dev` into a scratch folder; run `cd backend && ./mvnw -B verify` and `cd frontend && npm ci && npm run lint && npm test && npm run build` → verify: both exit 0; record test counts, skipped counts and whether a PDF was written.
2. Check that the docs, skills and decisions register exist (`docs/README.md`, `docs/decisions/ADR-000{1..4}`, `docs/hospital/hospital-questions.md`, `SKILLS.md`, `AGENTS.md`, `.claude/skills/`) → verify: each path listed with its status in the review notes.
3. Replace the TODO in CLAUDE.md "Tech stack" with: stack (with exact key versions and a pointer to ADR-0001), folder layout, and the exact commands (setup, run backend, run frontend, backend tests, frontend test/lint/build, reset DB, script tests) → verify: every listed command was run once in this branch, or the notes say why not (for example a long-running `dev` server started and stopped).
4. Write `docs/reviews/2026-12-20-sprint-0-exit.md`: the exit check items, met / not met, with the command output summary, and the open items (ADR-0001..0004 still Proposed, native-reader check AHMS-224) → verify: file exists and every item has evidence.
5. CHANGELOG entry under Unreleased / Added → verify: entry present, with the plan link.
