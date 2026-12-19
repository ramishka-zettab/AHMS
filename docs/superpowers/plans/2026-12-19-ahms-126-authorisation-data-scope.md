# AHMS-126: Authorisation and data-scope framework Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** every API request is checked on the server for permission and data scope, refusals return 403 in the `ApiError` shape and are audited, and a controller method without a permission check fails the build.

**Architecture:** Spring Security (stateless chain, method security, a `PermissionEvaluator`) in `com.zettab.ahms.security`. A signed-in user is an `AhmsPrincipal` built from the AHMS-118 tables. A `DataScope` object answers store, ward and own-record questions; `ScopeSql` puts those answers into queries as bound parameters. Login plugs in later through the `RequestAuthenticator` seam (AHMS-123).

**Tech Stack:** Java 21, Spring Boot 4.2.0, Spring Security (BOM-managed), JdbcTemplate, PostgreSQL via Testcontainers, JUnit 5, ArchUnit 1.5.1 (test scope).

**Spec:** `docs/superpowers/specs/2026-12-19-ahms-126-authorisation-data-scope-design.md`

## Global Constraints

- Permission checks use **permission keys**, never role names.
- 401 when nobody is signed in, 403 when refused; both bodies are `ApiError` (`code`, `messageKey`, `fieldErrors`, `traceId`). 403: code `FORBIDDEN`, message key `error.http.403`. 401: code `UNAUTHORIZED`, message key `error.http.401`.
- Open without sign-in: `/actuator/health`, `/v3/api-docs/**`, `/swagger-ui/**`. Everything else needs a signed-in user.
- Refusal audit event: action `ACCESS_REFUSED`, entity `api`, details reason `MISSING_PERMISSION` or `OUTSIDE_SCOPE`, plus `permission` (when known), `method`, `path` (no query string). Written in its own transaction (`REQUIRES_NEW`).
- Scope SQL uses bound parameters only. Empty allowed set gives `1 = 0`.
- New dependencies: `spring-boot-starter-security`, `spring-security-test` (BOM versions), `archunit-junit5` 1.5.1 in a pom property. Mention all three in the PR.
- No secrets, no personal data in logs or audit details. Tests, lint, build run before every commit that claims done.

## Review Focus

- A user with no roles (no grants, no scope) is refused everywhere, not treated as open. Pinned in Task 2 and Task 3.
- A user with two roles gets the union, and full beats limited for the same key. Pinned in Task 2.
- An unknown key in `@PreAuthorize` (typo) must fail a test, not lock everyone out silently. Pinned in Task 5.
- A refusal inside a request whose transaction rolls back still leaves the audit row. Pinned in Task 3.
- Scope helper with an empty store set must return no rows, never all rows. Pinned in Task 4.

---

### Task 1: Dependencies, security chain and sign-in seam

**Files:**
- Modify: `backend/pom.xml` (3 dependencies, `archunit.version` property)
- Create: `backend/src/main/java/com/zettab/ahms/security/RequestAuthenticator.java`, `SecurityConfig.java`, `ApiErrorWriter.java`
- Create (test tree): `backend/src/test/java/com/zettab/ahms/support/HeaderRequestAuthenticator.java`, `TestSecurityConfig.java`; modify `PostgresIntegrationTest.java` to import it
- Modify: `backend/src/test/java/com/zettab/ahms/audit/AuditLogControllerIT.java` (sign in with header)
- Test: `backend/src/test/java/com/zettab/ahms/security/SecurityChainIT.java`

**Interfaces:**
- Produces: `public interface RequestAuthenticator { Optional<Authentication> authenticate(HttpServletRequest request); }` (Spring beans of this type are all asked, first present wins). `ApiErrorWriter.write(HttpServletRequest, HttpServletResponse, HttpStatus, String code, String messageKey)` writes an `ApiError` with the request's trace id.
- Test helper: header `X-Test-User` (user id), `X-Test-Grants` (`key:F,key:L`), `X-Test-Stores` (`S1:FULL,S2:VIEW`), `X-Test-Wards` (`W1,W2`); builds an `AhmsPrincipal`-backed `Authentication`. Lives only in the test source tree.

- [ ] **Step 1: Write the failing tests** in `SecurityChainIT`: `healthIsOpenWithoutSignIn` (200), `openApiIsOpenWithoutSignIn` (200), `apiPathWithoutSignInIs401InApiErrorShape` (GET `/api/v1/nothing-here` → 401, body has `"code":"UNAUTHORIZED"`, `"messageKey":"error.http.401"`, matching `X-Trace-Id`), `signedInUnknownApiPathKeepsThe404Shape` (with `X-Test-User: u1` → 404 `NOT_FOUND`), `noGeneratedPasswordOrBasicAuth` (request with `Authorization: Basic ...` → still 401, no `WWW-Authenticate` header).
- [ ] **Step 2: Run** `./mvnw -B verify -Dit.test=SecurityChainIT` → FAIL (class `AhmsPrincipal` / starter missing, or all 200/404).
- [ ] **Step 3: Add the dependencies**, create `RequestAuthenticator`, `ApiErrorWriter`, and `SecurityConfig` (`@Configuration @EnableWebSecurity @EnableMethodSecurity`): stateless, CSRF off (token API, revisit in AHMS-123), `httpBasic`/`formLogin`/`logout` disabled, a private `OncePerRequestFilter` that asks every `RequestAuthenticator` bean and sets the context, entry point and access-denied handler via `ApiErrorWriter`.
- [ ] **Step 4: Create the test-tree authenticator** and import it in `PostgresIntegrationTest`; give the audit IT's `get()` the `X-Test-User` header only if the audit controller needs it (Task 5 adds the annotation).
- [ ] **Step 5: Run** the full `./mvnw -B verify` → existing tests green, `SecurityChainIT` green.
- [ ] **Step 6: Commit** `AHMS-126: add security chain with sign-in seam`.

### Task 2: Principal and loader

**Files:**
- Create: `security/AhmsPrincipal.java`, `security/PrincipalLoader.java`, `security/ScopeLevel.java` (`NONE`, `VIEW`, `FULL`)
- Test: `backend/src/test/java/com/zettab/ahms/security/PrincipalLoaderIT.java`, `AhmsPrincipalTest.java`

**Interfaces:**
- Produces: `public record AhmsPrincipal(String userId, Map<String, Boolean> grants, Map<String, ScopeLevel> storeScope, Set<String> wardIds)` with `boolean holds(String key)`, `boolean isLimited(String key)` (false when key absent), `ScopeLevel levelAt(String location)` (`NONE` when absent), all maps/sets copied immutable. `PrincipalLoader.load(long userId): Optional<AhmsPrincipal>` (empty when the user does not exist or status is not `ACTIVE`).

- [ ] **Step 1: Write failing tests.** `AhmsPrincipalTest`: `absentKeyIsNotHeldAndNotLimited`, `absentLocationIsNone`. `PrincipalLoaderIT` (inserts users and `user_role` rows inside a rolled-back transaction using the seeded roles): `doctorGetsSeededGrants` (holds `patient.view`, not `diagnosis.edit`, not `store1.view`), `userWithNoRolesHoldsNothing`, `fullGrantBeatsLimitedAcrossRoles` (ADMIN `store1.view` limited + STORE1_KEEPER full → not limited), `userStoreScopeIsLoaded`, `lockedOrUnknownUserLoadsNothing` (status `LOCKED` and a missing id → empty).
- [ ] **Step 2: Run** → FAIL (classes missing).
- [ ] **Step 3: Implement** the record and the loader (two parameterized `JdbcTemplate` queries: grants grouped by key with `bool_and(limited)`, and scope rows). Ward ids are empty until a ward assignment exists (follow-up issue).
- [ ] **Step 4: Run** both test classes → PASS.
- [ ] **Step 5: Commit** `AHMS-126: add principal and loader`.

### Task 3: Permission checks, 403 shape and refusal audit

**Files:**
- Create: `security/AhmsPermissionEvaluator.java`, `security/AccessRefusalAuditor.java`, `security/ScopeViolationException.java` (extends `AccessDeniedException`), `security/AhmsAuthentication.java` (token carrying the principal)
- Modify: `SecurityConfig.java` (expose the evaluator through a `MethodSecurityExpressionHandler`), `shared/error/GlobalExceptionHandler.java` (+ `AccessDeniedException` → 403)
- Test: `backend/src/test/java/com/zettab/ahms/security/PermissionRefusalIT.java` using a test-only controller `support/ProbeController.java` under `/api/v1/probe` (test tree), with `@PreAuthorize("hasPermission(null, 'pharmacy.dispense')")` and a second endpoint that throws `ScopeViolationException`.

**Interfaces:**
- Consumes: `AhmsPrincipal` (Task 2), `ApiErrorWriter` (Task 1), `AuditService.record(AuditEvent)`.
- Produces: `AccessRefusalAuditor.refused(String userId, String reason, String permissionOrNull, String method, String path)` annotated `@Transactional(propagation = REQUIRES_NEW)`.

- [ ] **Step 1: Write failing tests** in `PermissionRefusalIT`: `holderOfThePermissionGets200`, `missingPermissionIs403WithApiErrorShape`, `missingPermissionWritesAnAuditRow` (row with action `ACCESS_REFUSED`, user id, details contain `MISSING_PERMISSION` and `pharmacy.dispense`, path without query string), `outsideScopeIs403AndAuditedAsOutsideScope`, `userWithNoGrantsIsRefused` (Review Focus 1), `refusalAuditRowSurvivesARolledBackRequestTransaction` (Review Focus 4: probe endpoint is `@Transactional` and throws after the check).
- [ ] **Step 2: Run** → FAIL.
- [ ] **Step 3: Implement.** `AhmsPermissionEvaluator.hasPermission(Authentication, Object target, Object permission)` returns `principal.holds(key)` and stores the denied key as request attribute `ahms.denied.permission` when false. The 403 paths (handler method for `AccessDeniedException`, and the chain's access-denied handler) call `AccessRefusalAuditor` and `ApiErrorWriter`/`ApiError`.
- [ ] **Step 4: Run** → PASS; run full `verify`.
- [ ] **Step 5: Commit** `AHMS-126: enforce permissions and audit refusals`.

### Task 4: DataScope and scope SQL

**Files:**
- Create: `security/StoreAccess.java` (`READ`, `WRITE`), `security/DataScope.java`, `security/ScopeSql.java`, `security/SqlFragment.java`
- Test: `security/DataScopeTest.java` (unit, one test per rule), `security/ScopeSqlIT.java`

**Interfaces:**
- Produces: `DataScope.of(AhmsPrincipal): DataScope`; `Set<String> storeLocations(StoreAccess access, String actionKey)` (READ: level `VIEW` or `FULL`; WRITE: level `FULL` and `!isLimited(actionKey)` and `holds(actionKey)`); `void requireStore(String location, StoreAccess access, String actionKey)` throws `ScopeViolationException`; `boolean ownRecordsOnly(String key)` (holds and limited); `void requireWard(String wardId)`; `Set<String> wardIds()`. `record SqlFragment(String sql, List<Object> params)`. `ScopeSql.storeIn(String column, DataScope scope, StoreAccess access, String actionKey): SqlFragment` (`column IN (?,?)` or `1 = 0`); `ScopeSql.ownedBy(String column, DataScope scope, String key, String userId): SqlFragment` (`column = ?` when limited, `1 = 1` when full, `1 = 0` when not held). Column names are checked against `[a-z_][a-z0-9_.]*` and rejected otherwise.

- [ ] **Step 1: Write failing tests.** `DataScopeTest`: `readNeedsViewOrFull`, `writeNeedsFullLevelAndFullGrant`, `adminWithLimitedStoreGrantCannotWrite` (plan rule), `adminWithStoreRoleCanWrite` (merged full grant), `nurseOutsideOwnWardIsRefused`, `therapistLimitedGrantMeansOwnRecordsOnly`, `fullGrantMeansNotOwnRecordsOnly`, `doctorFromSeededDefaultsHasNoStoreAccess` (in the IT, loaded via `PrincipalLoader`). `ScopeSqlIT`: creates a temp table `ahms_scope_probe(id, location_code, owner)` with rows in `S1` and `S2`; `userScopedToS2CannotReadS1Rows` (Jira step 3 proof), `emptyScopeReturnsNoRows` (Review Focus 5), `ownedByNarrowsToTheUser`, `rejectsAColumnNameWithSqlInIt`.
- [ ] **Step 2: Run** → FAIL.
- [ ] **Step 3: Implement** the three types as specified above (pure functions on the principal; no database access).
- [ ] **Step 4: Run** → PASS.
- [ ] **Step 5: Commit** `AHMS-126: add data scope and scope SQL helpers`.

### Task 5: ArchUnit guard and the audit viewer

**Files:**
- Modify: `backend/pom.xml` (already has ArchUnit), `audit/AuditLogController.java` (`@PreAuthorize("hasPermission(null, 'audit.view')")` on the class; actor = signed-in user id), `AuditLogControllerIT.java` (sign in with `audit.view`; one test with a user lacking it → 403)
- Create: `security/PublicEndpoint.java` (marker annotation, no uses yet)
- Test: `backend/src/test/java/com/zettab/ahms/security/EndpointGuardArchTest.java`, fixture `backend/src/test/java/com/zettab/ahms/security/fixture/UnguardedController.java`, `PermissionKeysExistIT.java`

- [ ] **Step 1: Write failing tests.** `EndpointGuardArchTest`: `everyEndpointMethodIsGuarded` (rule over `com.zettab.ahms..` excluding the `fixture` package: public methods with a Spring mapping annotation must have `@PreAuthorize` on the method or class, or `@PublicEndpoint`); `theRuleFailsOnAnUnguardedController` (apply the same rule to the fixture package and assert it throws `AssertionError`, Jira step 1 proof). `PermissionKeysExistIT`: scans `@PreAuthorize` values in `com.zettab.ahms..` for `hasPermission(null, '<key>')` keys and asserts each exists in `core.permission` (Review Focus 3), plus `aTypoedKeyWouldBeCaught` on a sample string.
- [ ] **Step 2: Run** → FAIL (audit controller unguarded).
- [ ] **Step 3: Annotate** `AuditLogController`, replace `UNAUTHENTICATED_ACTOR` with the principal's user id (keep a fallback constant for a missing principal, which the chain makes unreachable), update the controller IT.
- [ ] **Step 4: Run** the full `./mvnw -B verify` → PASS.
- [ ] **Step 5: Commit** `AHMS-126: guard every endpoint and protect the audit viewer`.

### Task 6: Docs, negative-test template, changelog

**Files:**
- Create: `docs/testing/negative-test-template.md` (how to write the three negative tests every endpoint needs: no sign-in 401, signed in without the key 403 + audit row, outside scope no rows or 403; with the `X-Test-*` helper headers and a copy-paste example taken from `PermissionRefusalIT`)
- Modify: `docs/security/data-scope.md` (replace "Enforcement is AHMS-126" with how it is enforced and the ward-assignment gap), `docs/security/rbac-permissions.md` (one line on how limited is narrowed), `docs/README.md` (index entry), `CHANGELOG.md` (Added), `backend/README.md` if it lists dependencies or endpoints
- Use the negative-test template in this issue's own tests (Jira step 5): reference it from `PermissionRefusalIT` javadoc.

- [ ] **Step 1: Write the docs**; each statement must match the code (run `grep` for every class name used).
- [ ] **Step 2: Run** `./mvnw -B verify` and the frontend checks (`npm ci`, lint, test, build in `frontend/`) → all pass.
- [ ] **Step 3: Commit** `AHMS-126: document the authorisation framework`.
- [ ] **Step 4: Create the follow-up Jira issue** for ward assignment storage (nurse ward) and link it to AHMS-126.

## Self-review

- Spec coverage: goals 1 (Task 3, 5), 2 (Task 2, 4), 3 (Task 4), 4 (Task 1, 3), 5 (Task 6). Non-goals untouched. Doctor/stock rule: Task 4 test. Audit viewer annotation: Task 5.
- Names: `AhmsPrincipal`, `ScopeLevel`, `StoreAccess`, `DataScope`, `ScopeSql`, `SqlFragment`, `ScopeViolationException`, `RequestAuthenticator` are used with the same spelling in every task.
- Proportion: signatures, test names and assertions only; bodies are left to the implementer.

## What changed from the plan

- **Task 1:** `SecurityConfig` also declares an `AuthenticationManager` bean that refuses everything (`noPasswordSignInYet`). Without it Spring Boot creates a default user with a generated password; the plan's "no generated password" test needs it gone. AHMS-123 replaces it.
- **Task 1:** the test authenticator `HeaderRequestAuthenticator` builds an `AhmsAuthentication` (the token that carries the `AhmsPrincipal`), so it depends on Task 3's class; `AhmsAuthentication` was therefore created with the chain, not only in Task 3.
- **Task 3:** a class `AccessRefusals` was added. It turns a refused request into an `AccessRefusalAuditor` call and is shared by the MVC exception handler and the chain's access-denied handler, so the audit logic exists once. It never throws, so a failed audit write cannot turn a 403 into a 500.
- **Task 4:** `DataScope` also has `holds(String key)`, which `ScopeSql.ownedBy` needs to tell "not held" (`1 = 0`) from "held in full" (`1 = 1`). `doctorFromSeededDefaultsHasNoStoreAccess` lives in `ScopeSqlIT` (it needs the database), not in `DataScopeTest`; `DataScopeTest` also has `writeWithoutTheActionKeyIsRefusedEvenAtFullLevel`.
- **Task 5:** `AuditLogControllerIT.chainStatusReportsTheTamperedRow` now calls `AuditChainVerifier.verify()` instead of `AuditLogController.chainStatus()`: it called the controller in-process, which is now behind the permission check and has no signed-in user. The HTTP test `chainStatusIsIntactOverHttp` still covers the controller. `UnguardedController` (fixture) has no Spring stereotype so it is never a live endpoint. `ProbeController` already carried `@PreAuthorize`, so it is covered by the rule without an exclusion. The export actor is taken with `@AuthenticationPrincipal AhmsPrincipal`; `UNAUTHENTICATED_ACTOR` stays as the fallback for a missing principal.
- **Task 6:** `backend/README.md` does not exist, so nothing was changed there. The follow-up Jira issue (ward assignment storage) is created by the user, not in this branch.

- Review round 1: `ScopeSql.ownedBy` takes the user id as `long` (owner columns reference `core.app_user.id`, a bigint; binding a String failed in Postgres). A null location or ward is treated as outside the scope (403), not an error. The viewer-api config comment now says the API needs `audit.view`.
- Review round 2: `EndpointGuardArchTest` now requires the `@PreAuthorize` value to be exactly one `hasPermission(null, '<key>')` unless `@PublicEndpoint` is used (the fixture package has a second controller with `permitAll()` and a mixed expression to prove it).
