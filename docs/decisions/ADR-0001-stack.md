# ADR-0001: Technology stack, versions, package root and dev environment

- **Status:** Proposed (not approved). Needs review by M2 and M3 and approval by the team lead.
- **Jira:** AHMS-22 (also records the code-home decision from AHMS-18). Confirmed on 2026-12-17: AHMS-213 (Spring Boot line, C1) and AHMS-214 (package root, C2).
- **Date:** 2026-12-17
- **Approver:** team lead (pending)

## Context

The plan and the lost Phase 0 skeleton disagreed on several choices (conflicts C1, C2, C3). The plan says Spring Boot 3.x and WSL2; the skeleton used Spring Boot 4.2.0 and the package root `com.zettab.ahms`. The skeleton folder `C:\Work\ZettaB\AHMS` was not found on the development machine. Nothing is built yet, so every choice can still be made cleanly.

## Options

### Spring Boot line (conflict C1)

| Option | Reason | Risk |
|---|---|---|
| 3.5.x | What the plan text says | Free support ended 30 Jun 2026 (last open-source release 3.5.16); no free security fixes for a new system |
| 4.0.x | Supported | Oldest 4.x line; shortest remaining support |
| 4.1.x (4.1.3) | Supported, mature patch level | Already superseded by 4.2 (released the same day as 4.1.3) |
| **4.2.x (4.2.0)** | Current GA line (released 2026-11-19); what the skeleton used; springdoc-openapi 3.3.0 is built on it | Newest: only a `.0` release, so no patch releases yet. The backend check project built and passed its tests on it (see "Still to verify") |

### Package root (conflict C2)

| Option | Reason | Risk |
|---|---|---|
| `com.company.ahms` | What the plan text says | `company` is a placeholder, not a real name; renaming later touches every file and import |
| **`com.zettab.ahms`** | Names the real organisation; what the lost skeleton used | None found; nothing is built yet, so no rename cost |

### Dev environment

| Option | Reason | Risk |
|---|---|---|
| **WSL2 on a native Linux path** (for example `~/work/ahms`) | The plan advises it; Docker, file watching and Maven run faster and match the Linux servers | Each member needs WSL2 and Docker; check every machine builds |
| WSL2 with the code under `/mnt/c` | Files visible from Windows tools | The plan says to avoid it: slow file access and unreliable file watching |
| Windows native | No WSL2 setup | Paths, line endings and scripts differ from the Linux servers; the shell helpers in `scripts/` need a POSIX shell |

### Other stack choices

| Item | Choice | Reason | Risk |
|---|---|---|---|
| Java | 21 (LTS) | Matches the plan; above the Spring Boot 4 baseline of 17 | Java 25 (LTS) is a later option |
| Database | PostgreSQL 18.7 | Current 18.x minor on the PostgreSQL release page; minor upgrades need no dump/reload | Pin the minor in Docker Compose |
| Migrations | Flyway, version managed by the Spring Boot 4.2.0 BOM (12.11.0) | One managed version; do not override it (Flyway 13.x exists but is not managed) | None found |
| Frontend | Node 24 LTS, Vue 3 + TypeScript + Vite, Vuetify 3, Pinia, vue-i18n | Matches the plan | Vuetify 4, TypeScript 7 and Pinia 4 are now the npm `latest`, but TypeScript is held at 6.0.3 because `vue-tsc` 3.4.3 (the `.vue` type checker) requires `typescript <7` and fails with 7.0.2; the other versions below are the newest published; the pinned set was installed, built and type-checked together (see "Still to verify") |
| Reports | JasperReports 7.0.x line | Matches the plan | Loads on Spring Boot 4.2.0 in the backend check; PDF rendering is not tested until AHMS-102; 7.1.1 exists as a later option |
| Tests | Testcontainers for Java 2.0.x, managed by the Spring Boot BOM | One managed version | Module names changed in 2.x (for example `testcontainers-postgresql`); use the BOM, not 1.x artifacts |
| File storage | SeaweedFS 4.59, S3 API (local and tests); production server not chosen | AHMS-63: the plan named MinIO, whose community edition is reported archived | The code uses only the S3 API, so the server can change. SeaweedFS has had security advisories: keep only its S3 port reachable |
| S3 client | AWS SDK for Java 2.61.9 (`s3`, `url-connection-client`) | The standard S3 client; no Netty or Apache client | A large dependency; SDK checksum extras are set to "when required" for non-AWS servers |

## Decision

1. **Code home (AHMS-18, see [code-home.md](code-home.md)):** this GitHub repository is the only code home. Nothing is imported; `backend/` and `frontend/` start fresh in AHMS-77 and AHMS-83.
2. **Spring Boot 4.2.0** on Java 21 (confirmed by Ramishka Madhushan on AHMS-213, 2026-12-17).
3. **Package root:** `com.zettab.ahms` (confirmed by Ramishka Madhushan on AHMS-214, 2026-12-17).
4. **Dev environment:** WSL2 on a native Linux path, not `/mnt/c` and not Windows native.
5. **Pinned versions** (looked up on Maven Central and npm on 2026-12-17):

| Item | Exact version | Source of the version |
|---|---|---|
| Spring Boot | 4.2.0 | Maven Central, `spring-boot-starter-parent` |
| Spring Framework | 7.1.0 | managed by the Spring Boot BOM |
| Flyway | 12.11.0 | managed by the Spring Boot BOM |
| PostgreSQL JDBC driver | 42.7.14 | managed by the Spring Boot BOM |
| Testcontainers (Java) | 2.0.5 | managed by the Spring Boot BOM |
| AWS SDK for Java (S3) | 2.61.9 | Maven Central, `software.amazon.awssdk:s3` |
| SeaweedFS | 4.59 (image pinned by digest in `infra/docker-compose.yml`) | Docker Hub, `chrislusf/seaweedfs` |
| springdoc-openapi (`springdoc-openapi-starter-webmvc-ui`) | 3.3.0 | Maven Central; its parent is Spring Boot 4.2.0 |
| JasperReports | 7.0.8 | Maven Central, newest of the 7.0.x line |
| Apache POI (`poi-ooxml`), added by AHMS-80 for XLSX import, approved by the project owner 2026-12-29 | 6.0.1 | Maven Central |
| PostgreSQL (server) | 18.7 | postgresql.org release notes |
| Node | 24.24.0 (24 LTS line) | npm |
| Vue | 3.5.47 | npm |
| Vuetify | 3.13.8 (newest 3.x) | npm |
| Vite | 8.4.4 | npm |
| `@vitejs/plugin-vue` | 6.1.1 | npm |
| TypeScript | 6.0.3 (newest 6.x; `vue-tsc` 3.4.3 needs `<7`) | npm |
| vue-tsc | 3.4.3 | npm |
| Pinia | 4.1.1 | npm |
| vue-i18n | 11.5.2 | npm |

Versions marked "managed" are not written in `pom.xml`; the Spring Boot BOM supplies them. Everything else is pinned exactly (no ranges). The npm and Node pins are enforced when the frontend skeleton (AHMS-83) writes exact versions in `package.json` and a `.nvmrc`; until then they are the verified set, not an enforced one.

Added by AHMS-30: **Trivy 0.77.0** (container image pinned by digest in `scripts/scan-dependencies`) scans dependencies in CI, and `tomcat.version` is set to 11.0.29 in `pom.xml` (CVE-2026-118028) until the Spring Boot BOM has it.

Added by AHMS-45: the server images are **nginx 1.30.9** (`nginxinc/nginx-unprivileged`, package from nginx.org) and **Eclipse Temurin 21**, base images pinned by digest in `infra/Dockerfile.*`.

### Still to verify before this ADR is Accepted
- A minimal backend build proving Flyway, springdoc, JasperReports and Testcontainers work together on Spring Boot 4.2.0. **Mostly done, one part still open.** Done on 2026-12-17, without Docker: the throwaway project from `scripts/adr-0001-backend-check.sh` (JDK 21.0.13, Maven 3.9.16) ran with a portable PostgreSQL 18.7 server on localhost instead of a container. `mvn verify` gave BUILD SUCCESS with 3 tests passing: Flyway applied the baseline migration to PostgreSQL 18.7, springdoc served `/v3/api-docs` containing the test route, and JasperReports 7.0.8 loaded. Maven resolved exactly Flyway 12.11.0, springdoc 3.3.0, JasperReports 7.0.8 and Testcontainers 2.0.5. **Still open:** the script as committed (Testcontainers starting a `postgres:18.7` container) has never run, because Docker is not available on that machine; Testcontainers was only resolved and compiled. A member with Docker must run `scripts/adr-0001-backend-check.sh` unmodified before this ADR is Accepted.
- ~~A minimal frontend build with the versions above.~~ **Done on 2026-12-17, on Node 24.24.0** (the pinned version; checksum-verified portable zip): a scratch app using exactly Vue 3.5.47, Vuetify 3.13.8, Pinia 4.1.1, vue-i18n 11.5.2, Vite 8.4.4, `@vitejs/plugin-vue` 6.1.1, TypeScript 6.0.3 and `vue-tsc` 3.4.3 installed with no invalid peer dependencies, `vite build` succeeded, and `tsc --noEmit` and `vue-tsc --noEmit` (with a `<script setup lang="ts">` component) passed. `vue-tsc` also reported a deliberate type error in a `.vue` file, so it does check. **Finding:** the first pin, TypeScript 7.0.2, does not work with `vue-tsc` 3.4.3 (it needs `typescript <7`; `vue-tsc` crashed with `ERR_PACKAGE_PATH_NOT_EXPORTED`), so TypeScript is pinned to 6.0.3. Move to TypeScript 7 only when a `vue-tsc` release supports it. `@vitejs/plugin-vue` 6.1.1 is a pin added by this check. The real app is still to be built in AHMS-83.
- Every member's machine builds under WSL2.
- Review by M2 and M3; approval by the team lead.

## Consequences
- Backend code goes under `com.zettab.ahms`.
- AHMS-77 (backend skeleton) and AHMS-83 (frontend skeleton) use the versions pinned here.
- Every member's machine must build under WSL2 before this ADR is accepted.

## Sources
- Spring Boot 3.5 end of support and 3.5.16: https://spring.io/blog/2026/06/25/spring-boot-3-5-16-available-now/
- Spring Boot 4.1.0 / 4.1.1: https://spring.io/blog/2026/06/10/spring-boot-4/ , https://spring.io/blog/2026/08/20/spring-boot-4-1-1-available-now/
- Spring Boot 4.2.0 and the managed versions: https://repo1.maven.org/maven2/org/springframework/boot/spring-boot-dependencies/4.2.0/spring-boot-dependencies-4.2.0.pom
- Spring Boot 4.1.3 and 4.2.0 published together (both artifacts dated 2026-11-19 on Maven Central): https://repo1.maven.org/maven2/org/springframework/boot/spring-boot/4.1.3/ and https://repo1.maven.org/maven2/org/springframework/boot/spring-boot/4.2.0/
- springdoc-openapi 3.3.0 parent: https://repo1.maven.org/maven2/org/springdoc/springdoc-openapi/3.3.0/springdoc-openapi-3.3.0.pom
- PostgreSQL 18.7: https://www.postgresql.org/docs/18/release-18-7.html
