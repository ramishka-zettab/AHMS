# AHMS-77: Backend skeleton

Jira: AHMS-77 (depends on AHMS-18 done, AHMS-88 done, AHMS-22 **not yet approved**). Source: `plan.md` AHMS-77, ADR-0001.

## Decisions (user, 2026-12-17)
- Build and run natively on Windows (no Docker, no WSL2 on this laptop). ADR-0001 names WSL2; this is a recorded deviation for this machine only.
- Local checks run against the PostgreSQL 17 already on the laptop (ADR pins 18.7). Not the pinned version.
- Testcontainers base class is written as ADR-0001 says. It is skipped automatically when Docker is missing. With `AHMS_TEST_DB_URL` set, the same tests run against a native PostgreSQL instead.

## Design calls made by Claude (to confirm in review)
- Dependencies: only what the ticket needs (web, JPA for `ddl-auto=validate`, Flyway, Actuator, Validation, springdoc 3.3.0, Testcontainers). JasperReports is **not** added yet.
- `local` profile imports `../.env` so `./mvnw spring-boot:run` reads the file `scripts/setup` writes. `staging` and `prod` read the environment only.
- Schemas in `V001`: the 13 in the `docs/database.md` outline of `plan.md` (`core, patient, opd, clinical, ayurveda, treatment, ipd, pharmacy, stores, mfg, billing, sync, audit`). `docs/database.md` (AHMS-47) does not exist yet, and the ticket text ("13 schemas, plus sync and audit") could mean 15. Later migrations can add schemas.
- `Money` never rounds silently: more than 2 decimals throws.
- Structured logs use Spring Boot's built-in JSON format; no request or body logging, so no personal data.

## Steps
1. `pom.xml` + Maven wrapper → verify: `./mvnw -v` runs on JDK 21.
2. Tests first for `shared/` (error shape, paging, `Money`, clock, trace id) → verify: they fail to compile/run.
3. Implement `shared/` → verify: unit tests pass.
4. Profiles `application*.yml`, `V001__baseline_schemas.sql`, Actuator health only, springdoc `/api/v1` → verify: integration test sees Flyway applied, health UP, OpenAPI JSON.
5. Testcontainers base class with native-PostgreSQL fallback → verify: skipped cleanly without Docker or env; runs with `AHMS_TEST_DB_URL`.
6. `docs/api/conventions.md`, README, CHANGELOG → verify: `./mvnw verify` passes.
