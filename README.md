# AHMS: Ayurvedic Hospital Management System

AHMS is one web application for a single-branch Ayurvedic hospital in Sri Lanka. It covers patient registration, OPD, pharmacy, two stores (Head Office and Manufacturing), treatments and packages, inpatient care, billing and reports. It works in English, Sinhala and Tamil, and keeps working when a computer loses its connection. AHMS records what clinicians decide; it never diagnoses, prescribes or invents a tax rate or threshold.

> **Status:** Sprint 0 (foundation). The backend and frontend do not exist yet. They are built in AHMS-77 and AHMS-83. The database setup (step 1 below) works now (AHMS-88); steps 2 and 3 work only after those tasks are merged.

## Prerequisites

These versions are proposed in ADR-0001 (AHMS-22), which is still a draft. They become final when it is approved.

- Java 21
- Node.js 24 LTS
- Docker with Docker Compose v2.1 or later (`docker compose up --wait`)
- `openssl` (used by `scripts/setup` to generate local secrets)
- Windows users: work inside WSL2 on a native Linux path (for example `~/work/ahms`), not under `/mnt/c` (proposed in ADR-0001)

## Quick start (step 1 works now; steps 2 and 3 need AHMS-77 and AHMS-83)

```bash
# 1. Create .env, generate local secrets and start the database
#    (PostgreSQL 18.7, bound to 127.0.0.1 only). Safe to run again.
scripts/setup

# 2. Run the backend (migrates an empty database on start)
cd backend && ./mvnw spring-boot:run

# 3. Run the frontend
cd frontend && npm install && npm run dev
```

`scripts/setup` copies `.env.example` to `.env` and generates `DB_PASSWORD` and `JWT_SECRET` locally. Never commit `.env`.

To wipe the local database and start empty: `scripts/reset-db` (asks for confirmation; `--yes` skips it).
To check the scripts without Docker: `bash scripts/tests/test-dev-scripts.sh`.

## Tests

```bash
cd backend && ./mvnw verify      # unit and integration tests (Testcontainers)
cd frontend && npm test          # frontend tests
```

## Where things are

| Folder | What is in it |
|---|---|
| `backend/` | Spring Boot modular monolith |
| `frontend/` | Vue 3 + TypeScript + Vite + Vuetify |
| `infra/` | Docker Compose, reverse proxy, backup scripts |
| `scripts/` | Developer helper scripts |
| `docs/` | All lasting documentation (decisions, architecture, hospital questions, runbooks) |

## How we work

Every change follows the quality flow in [CLAUDE.md](CLAUDE.md): a Jira issue (`AHMS-<n>`), a branch from `dev`, tests first, a changelog entry, and a pull request into `dev` that a human merges. AI agents also read [AGENTS.md](AGENTS.md) and [SKILLS.md](SKILLS.md). The documentation index is [docs/README.md](docs/README.md).
