# Sprint 0 exit check

- **Date:** 2026-12-20
- **Jira:** [AHMS-113](https://zettabv2.atlassian.net/browse/AHMS-113) (epic M00, AHMS-1)
- **Checked commit:** `fd28195d532cf669a4544a35676c82ce29afbd15` (tip of `dev`, fresh `git clone --branch dev`)
- **Machine:** Windows 11, JDK 21.0.13, Node 24.15.0 (`frontend/.nvmrc` pins 24.24.0), Docker Desktop 29.10.2
- **Plan:** [2026-12-20-ahms-113-tech-stack-sprint0-exit.md](../superpowers/plans/2026-12-20-ahms-113-tech-stack-sprint0-exit.md)

## The exit check

From the M00 epic: "a clean clone builds both apps and prints a Sinhala/Tamil PDF. Docs, skills and the decisions register exist."

## Result

| Item | Result | Evidence |
|---|---|---|
| Clean clone builds the backend | Met | `cd backend && ./mvnw -B verify`: exit 0, `BUILD SUCCESS`, 5:04 min |
| Backend unit tests (Surefire) | Met | 80 run, 0 failures, 0 errors, 0 skipped |
| Backend integration tests (Failsafe, Testcontainers `postgres:18.7`) | Met | 128 run, 0 failures, 0 errors, 0 skipped. Docker was available, so none were skipped |
| Clean clone builds the frontend | Met | `cd frontend && npm ci && npm run lint && npm test && npm run build`: every step exit 0 |
| Frontend lint | Met | oxlint, ESLint and `prettier --check` passed |
| Frontend tests | Met | Vitest: 11 files, 60 tests passed, 0 failed |
| Frontend build | Met | `vue-tsc --noEmit` and `vite build` passed (691 modules). One warning: a JS chunk of 788 kB is over the 500 kB limit |
| Prints a Sinhala/Tamil PDF (JasperReports) | Met, machine check only | `PdfSpikeTest` passed (1 test, 14.5 s); wrote `backend/target/pdf-spike/jasper.pdf` (60 314 bytes) and `jasper.png` |
| Prints a Sinhala/Tamil PDF (Chromium) | Met, machine check only | `ChromiumPdfSpikeTest` passed (1 test, 9.1 s, not skipped); wrote `backend/target/pdf-spike/chromium.pdf` (82 251 bytes) and `chromium.png` |
| `docs/README.md` | Met | Exists; indexes the docs |
| `docs/decisions/ADR-0001` to `ADR-0004` | Met (exist), not approved | See statuses below |
| `docs/hospital/hospital-questions.md` | Met | Exists |
| `SKILLS.md`, `AGENTS.md` | Met | Both exist at the repo root |
| `.claude/skills/` | Met | Holds `ahms-domain-rules/SKILL.md` |
| CLAUDE.md "Tech stack" filled in | Met | Replaced the TODO in this branch (AHMS-113) |

## ADR statuses

| ADR | Status |
|---|---|
| ADR-0001 stack | Proposed. Needs review by M2 and M3 and approval by the team lead |
| ADR-0002 offline | Proposed. Needs review by M2 and M1 and approval by the team lead |
| ADR-0003 PDF | Proposed. The native-reader check is not done |
| ADR-0004 hosting | Proposed. Needs approval by the team lead and management |

## What the PDF check does and does not prove

The two spike tests build the PDF, extract its text with PDFBox and render it to an image; they passed. That shows the fonts embed and the pipeline runs on a clean clone. It does not show that every Sinhala and Tamil glyph reads correctly to a native reader. The PDFBox run also logged `No Unicode mapping for CID` warnings for the embedded Noto Sinhala and Tamil fonts; the tests still passed and the warnings are about text extraction, not about how the PDF looks.

## Open items

1. ADR-0001 to ADR-0004 are all still **Proposed**; none is approved. CLAUDE.md says so for ADR-0001.
2. The native-reader glyph check ([AHMS-224](https://zettabv2.atlassian.net/browse/AHMS-224), sheet in `docs/decisions/ADR-0003-pdf/native-reader-check-sheet.md`) is not done. ADR-0003 stays Proposed until it is.
3. Not run in this check (no Docker daemon was available, and no database was faked):
   - `bash scripts/tests/test-dev-scripts.sh`: **run on 2026-12-20** after merging `dev` into this branch; it printed "All checks passed" (one case skipped because port 5432 is in use on this machine). It exercises `scripts/setup` and `scripts/reset-db` with a stand-in for Docker.
   - `scripts/setup` and `scripts/reset-db --yes` against real Docker: **not run**. The Docker daemon did not answer on this machine (`docker info` hung), and `reset-db` wipes the local database volume. Open human action: someone with a working Docker Desktop runs both once, plus `./mvnw spring-boot:run -Dspring-boot.run.profiles=local` after setup, and reports anything in CLAUDE.md that is wrong (also noted in a Jira comment on AHMS-113).
   - Backend `./mvnw spring-boot:run -Dspring-boot.run.profiles=local`: started and reached Tomcat initialisation, then stopped with exit 1 because there was no `.env` (no `DB_HOST`, `DB_PORT`, `DB_NAME`) and so no database. The backend was not shown to start against a database outside the integration tests.
   - The AHMS_TEST_DB_* fallback (tests without Docker) was not run.
4. Frontend dev server (`npm run dev`) was started: Vite 8.4.4 printed `Local: http://localhost:5173/` and was then stopped.
5. `npm ci` reported 5 moderate vulnerabilities in dependencies; not looked into here.
6. The frontend production JS chunk is over 500 kB (warning only).
7. The native Node used was 24.15.0, not the pinned 24.24.0; the README already notes 24.15.0 works.
