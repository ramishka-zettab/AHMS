# AHMS: Ayurvedic Hospital Management System

AHMS is one web application for a single-branch Ayurvedic hospital in Sri Lanka. It covers patient registration, OPD, pharmacy, two stores (Head Office and Manufacturing), treatments and packages, inpatient care, billing and reports. It works in English, Sinhala and Tamil, and keeps working when a computer loses its connection. AHMS records what clinicians decide; it never diagnoses, prescribes or invents a tax rate or threshold.

> **Status:** Sprint 0 (foundation). The backend exists (AHMS-77); the frontend does not yet (AHMS-83). Steps 1 and 2 below work now; step 3 works after AHMS-83 is merged.

## Prerequisites

These versions are proposed in ADR-0001 (AHMS-22), which is still a draft. They become final when it is approved.

- Java 21
- Node.js 24 LTS
- Docker with Docker Compose v2.1 or later (`docker compose up --wait`)
- `openssl` (used by `scripts/setup` to generate local secrets)
- Windows users: ADR-0001 proposes WSL2 on a native Linux path (for example `~/work/ahms`), not under `/mnt/c`. Where WSL2 and Docker are not possible, the backend also builds natively on Windows with JDK 21 (`backend/mvnw.cmd`, or `./mvnw` in Git Bash) and a locally installed PostgreSQL; set `AHMS_TEST_DB_URL` for the integration tests (see Tests). Check the PostgreSQL version you use: ADR-0001 pins 18.7, and the Testcontainers tests use that exact image.

  Without Docker, `scripts/setup` cannot start the database, so do it by hand: create an empty database and user in your PostgreSQL, copy `.env.example` to `.env`, fill `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USER` and `DB_PASSWORD` (bare `KEY=value` lines, no quotes), then run `cd backend && ./mvnw spring-boot:run -Dspring-boot.run.profiles=local` from the `backend` folder.

## Quick start (steps 1 and 2 work now; step 3 needs AHMS-83)

```bash
# 1. Create .env, generate local secrets and start the database
#    (PostgreSQL 18.7, bound to 127.0.0.1 only). Safe to run again.
scripts/setup

# 2. Run the backend (migrates an empty database on start)
cd backend && ./mvnw spring-boot:run -Dspring-boot.run.profiles=local

# 3. Run the frontend
cd frontend && npm install && npm run dev
```

`scripts/setup` copies `.env.example` to `.env` and generates `DB_PASSWORD` and `JWT_SECRET` locally. Never commit `.env`.

To wipe the local database and start empty: `scripts/reset-db` (asks for confirmation; `--yes` skips it).
To check the scripts without Docker: `bash scripts/tests/test-dev-scripts.sh`.

## Tests

```bash
cd backend && ./mvnw verify      # unit tests, then integration tests (Testcontainers)
cd frontend && npm test          # frontend tests
```

Integration tests need PostgreSQL. With Docker they start one themselves (Testcontainers). Without Docker, create an empty throwaway database whose name ends in `_test` (for example `ahms_test`; the tests refuse other names), export `AHMS_TEST_DB_URL`, `AHMS_TEST_DB_USER` and `AHMS_TEST_DB_PASSWORD` in your shell (they are not read from `.env`; see `.env.example`), and run the same command. If neither is available the integration tests are skipped and say so.

## Where things are

| Folder | What is in it |
|---|---|
| `backend/` | Spring Boot modular monolith |
| `frontend/` | Vue 3 + TypeScript + Vite + Vuetify |
| `infra/` | Docker Compose, reverse proxy, backup scripts |
| `scripts/` | Developer helper scripts |
| `docs/` | All lasting documentation (decisions, architecture, hospital questions, runbooks) |
| `automation/` | Local runner that works through Jira issues with Claude Code, plus its dashboard (see [automation/README.md](automation/README.md)) |

## How we work

Every change follows the quality flow in [CLAUDE.md](CLAUDE.md): a Jira issue (`AHMS-<n>`), a branch from `dev`, tests first, a changelog entry, and a pull request into `dev` (merged after a clean review-fix loop with green CI; only a human merges into `main`). AI agents also read [AGENTS.md](AGENTS.md) and [SKILLS.md](SKILLS.md). The documentation index is [docs/README.md](docs/README.md).
