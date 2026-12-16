# ADR-0001: Technology stack, versions, package root and dev environment

- **Status:** Proposed (not approved). Needs review by M2 and M3 and approval by the team lead.
- **Jira:** AHMS-22 (also records the code-home decision from AHMS-18)
- **Date:** 2026-12-17
- **Approver:** team lead (pending)

## Context

The plan and the lost Phase 0 skeleton disagreed on several choices (conflicts C1, C2, C3). The skeleton folder `C:\Users\...\ZettaB\AHMS` was not found on the development machine. Nothing is built yet, so every choice can still be made cleanly.

## Options

### Spring Boot line (conflict C1)

| Option | Reason | Risk |
|---|---|---|
| 3.5.x | What the plan text says | Free support ended 30 Jun 2026 (last open-source release 3.5.16); no free security fixes for a new system |
| 4.0.x | Supported | One source says free support ends Dec 2026 |
| **4.1.x** | Supported, current line (4.1.1 released Aug 2026) | Newer: library compatibility must be checked (see "To pin") |

### Other stack choices

| Item | Choice | Reason | Risk |
|---|---|---|---|
| Java | 21 (LTS) | Matches the plan; above the Spring Boot 4 baseline of 17 | Java 25 (LTS) is a later option |
| Database | PostgreSQL 18.7 | Current 18.x minor as of 2026-11-12; minor upgrades need no dump/reload | Pin the minor in Docker Compose |
| Migrations | Flyway, version managed by the Spring Boot 4.1 BOM (12.4.0 at 4.1.0) | One managed version | None found |
| Frontend | Node 24 LTS, Vue 3 + TypeScript + Vite, Vuetify 3, Pinia, vue-i18n | Matches the plan | Exact versions still to pin |
| Reports | JasperReports (7.0.x line) | Matches the plan | Spring Boot 4 compatibility not verified |
| Tests | Testcontainers for Java (2.0.x line) | Matches the plan | Exact version to confirm on Maven Central |
| Dev environment | WSL2 with a native Linux path (for example `~/work/ahms`) | The plan advises it; Docker, file watching and Maven run faster and match the Linux servers | Each member needs WSL2 and Docker; check every machine builds |

## Decision

1. **Code home (AHMS-18):** this GitHub repository is the only code home. Nothing is imported; `backend/` and `frontend/` start fresh in AHMS-77 and AHMS-83.
2. **Spring Boot 4.1.x** on Java 21.
3. **Package root:** `com.zettab.ahms` (conflict C2).
4. **Dev environment:** WSL2 on a native Linux path, not `/mnt/c` and not Windows native.
5. The other stack choices are as listed in the table above.

### To pin before approval (Done-when needs exact versions)
- Spring Boot 4.1.x patch (4.1.1 at time of writing) and its managed Spring Framework 7.0.x.
- springdoc-openapi version that supports Spring Boot 4.1.
- JasperReports 7.0.x patch that builds on Spring Boot 4.1.
- Testcontainers, Vue, Vuetify, Vite and Node 24.x exact versions.
- A minimal backend build (`./mvnw verify`) proving Flyway, springdoc, JasperReports and Testcontainers work together. It has not been run: the machine used to write this ADR has no Java or Docker.

## Consequences
- Backend code goes under `com.zettab.ahms`.
- AHMS-77 (backend skeleton) and AHMS-83 (frontend skeleton) use the versions pinned here.
- Every member's machine must build under WSL2 before this ADR is accepted.

## Sources
- Spring Boot 3.5 end of support and 3.5.16: https://spring.io/blog/2026/06/25/spring-boot-3-5-16-available-now/
- Spring Boot 4.1.0 / 4.1.1: https://spring.io/blog/2026/06/10/spring-boot-4/ , https://spring.io/blog/2026/08/20/spring-boot-4-1-1-available-now/
- PostgreSQL 18.7: https://www.postgresql.org/docs/18/release-18-7.html
