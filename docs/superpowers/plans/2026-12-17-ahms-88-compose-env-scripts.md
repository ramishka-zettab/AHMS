# AHMS-88: Local Docker Compose, `.env.example`, dev scripts

Jira: AHMS-88 (depends on AHMS-34, done; unblocks AHMS-77). Source: `plan.md` AHMS-88, ADR-0001.

## Design (approved in conversation, 2026-12-17)

- "No values" in `.env.example` means **no secrets**. Non-secret local defaults are committed
  (`DB_HOST=127.0.0.1`, `DB_PORT=5432`, `DB_NAME=ahms`, `DB_USER=ahms`, `API_BASE_URL`).
  Secrets (`DB_PASSWORD`, `JWT_SECRET`, `STORAGE_*`, `JIRA_API_TOKEN`) stay blank.
- Compose refuses to start while `DB_PASSWORD` is blank.
- `scripts/setup` creates `.env` from the example, generates `DB_PASSWORD` and `JWT_SECRET` locally
  (never overwriting existing values), then starts the database and waits until it is healthy.
- `scripts/reset-db` asks for confirmation, deletes the database volume and starts a fresh database.
- Bash only (WSL2 on Linux, per ADR-0001). Database image pinned to PostgreSQL 18.7 (ADR-0001).

## Steps

1. Test first: `scripts/tests/test-dev-scripts.sh` drives both scripts with a stub `docker` →
   verify: fails before the scripts exist.
2. `infra/docker-compose.yml` → verify: `docker compose config` renders (needs Docker; see gaps).
3. `.env.example` → verify: no secret values; every variable the compose file reads is listed.
4. `scripts/setup` → verify: stub test (creates `.env`, fills secrets, keeps existing ones, idempotent).
5. `scripts/reset-db` → verify: stub test (aborts without confirmation, wipes volume with it).
6. README quick start, CHANGELOG → verify: commands in README match the scripts.
