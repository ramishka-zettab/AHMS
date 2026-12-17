# AHMS: Ayurvedic Hospital Management System

AHMS is one web application for a single-branch Ayurvedic hospital in Sri Lanka. It covers patient registration, OPD, pharmacy, two stores (Head Office and Manufacturing), treatments and packages, inpatient care, billing and reports. It works in English, Sinhala and Tamil, and keeps working when a computer loses its connection. AHMS records what clinicians decide; it never diagnoses, prescribes or invents a tax rate or threshold.

> **Status:** Sprint 0 (foundation). The backend and frontend do not exist yet. They are built in AHMS-77 and AHMS-83, and the Docker Compose file in AHMS-88. The commands below work only after those tasks are merged.

## Prerequisites

These versions are proposed in ADR-0001 (AHMS-22), which is still a draft. They become final when it is approved.

- Java 21
- Node.js 24 LTS
- Docker with Docker Compose
- Windows users: work inside WSL2 on a native Linux path (for example `~/work/ahms`), not under `/mnt/c` (proposed in ADR-0001)

## Quick start (available after AHMS-88, AHMS-77 and AHMS-83)

```bash
# 1. Start the local database (PostgreSQL, bound to 127.0.0.1 only)
cd infra && docker compose up -d && cd ..

# 2. Run the backend (migrates an empty database on start)
cd backend && ./mvnw spring-boot:run

# 3. Run the frontend
cd frontend && npm install && npm run dev
```

Copy `.env.example` to `.env` and fill in values locally. Never commit `.env`.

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

Every change follows the quality flow in [CLAUDE.md](CLAUDE.md): a Jira issue (`AHMS-<n>`), a branch from `dev`, tests first, a changelog entry, and a pull request into `dev` that a human merges. AI agents also read [AGENTS.md](AGENTS.md) and [SKILLS.md](SKILLS.md). The documentation index will be `docs/README.md` (AHMS-36).
