# AHMS-126: Authorisation and data-scope framework (design)

Jira: [AHMS-126](https://zettabv2.atlassian.net/browse/AHMS-126). Source: [PLAN] Access ("every request is filtered by the user's stores and roles on the server"), Data scope table, conflict C15. Depends on AHMS-118 (identity schema, merged) and AHMS-131 (audit log, merged). Written 2026-12-19 in autonomous mode: the requirements are the Jira issue, the choices below are marked **my call**.

## Intent

Every API request is checked on the server: first "may this user do this action" (permission key), then "may they see this row" (data scope). Hiding a menu item is not security. A refused request returns 403 in the single error shape and leaves an audit row. A new endpoint without a permission check must fail the build.

## Goals

1. A permission check on every controller method, written as `@PreAuthorize("hasPermission(null, '<key>')")`, and an ArchUnit test that fails when a controller method has none.
2. A `DataScope` object per signed-in user with the rules that the data can express today: allowed store locations (read or write), "own records only" for limited grants, nurse wards, and the doctor/stock rules.
3. SQL helpers that put the scope into a query (search, report, export, print) as bound parameters, and a test that proves a user scoped to Store 2 cannot read Store 1 rows.
4. 403 for a missing permission or a row outside the scope; 401 when nobody is signed in. Both use `ApiError`. A refusal writes an audit event.
5. A negative-test template and a test helper, used by this issue's own tests.

## Non-goals

- Login, tokens, password rules, idle lock: AHMS-123. This issue defines the seam (`RequestAuthenticator`) it plugs into.
- Admin screens for users, roles and store scope: AHMS-137, AHMS-141. Frontend menu: AHMS-153.
- The report framework itself (AHMS-146) and any patient, stock or ward table: those modules do not exist yet. This issue ships the helper they must call.
- The audit viewer screen and the `audit.view` UX: AHMS-229. Only the permission annotation and the signed-in actor are touched here, because they are direct consequences of securing `/api/**`.

## Anti-goals

- No permission check that only hides something in the UI.
- No hard-coded role names in checks: code asks for **permission keys** and scope, never "is DOCTOR". (A role is just a bundle admin can change.)
- No SQL built from strings with user input; scope fragments use bound parameters.
- No default-open behaviour: without a signed-in user every `/api/**` request is refused.

## Constraints

- Rule from conflict C15 (AHMS-180, still To Do): action-level permission keys plus a data-scope layer, as the [PLAN] requires. AHMS-118 already built the schema that way. **Assumption:** this rule is confirmed; if AHMS-180 changes it, this issue is revisited.
- Spring Boot 4.2.0 (ADR-0001). New dependencies: `spring-boot-starter-security` and `spring-security-test` (versions managed by the Boot parent, so pinned by it) and ArchUnit `archunit-junit5` 1.5.1 (pinned property, test scope, named by the Jira issue).
- Existing API and tests must keep working: health, OpenAPI document and the single 404 error shape stay reachable without sign-in (the audit viewer API is off outside local/test).

## Approaches considered

| Approach | Trade-off |
|---|---|
| **A. Spring Security with method security, a `PermissionEvaluator`, and a `DataScope` service (chosen).** | One more dependency, but it is the standard place for AHMS-123's tokens too, the Jira step names `@PreAuthorize`, and refusals flow through well-known 401/403 handlers. |
| B. A home-made `@RequiresPermission` annotation and a `HandlerInterceptor`. | No dependency, but we would rebuild security primitives and AHMS-123 would still need Spring Security. |
| C. Database row-level security in PostgreSQL. | Strong, but needs a per-request session user, breaks the shared connection pool model and offline sync. Out of proportion for R1. |

**My call: A.** The issue text already assumes it.

## Design

Package `com.zettab.ahms.security`.

- `AhmsPrincipal` (record): user id, permission grants (`key -> limited`), store scope (`location -> NONE|VIEW|FULL`), ward ids. Immutable.
- `PrincipalLoader`: builds a principal from the AHMS-118 tables for a user id. A user with several roles gets the union of grants; for the same key, a **full** grant beats a **limited** one. AHMS-123 calls it after it has checked the password.
- `RequestAuthenticator` (interface): `Optional<Authentication> authenticate(HttpServletRequest)`. The security filter chain asks every registered authenticator. AHMS-123 adds the JWT one. In the test source tree a header-based one lets HTTP-level tests sign in; it is not on the production class path.
- `SecurityConfig`: stateless chain; `/actuator/health`, `/v3/api-docs/**`, `/swagger-ui/**` open; everything else needs a signed-in user; no basic auth, no form login, no generated password; 401 and 403 from the chain use `ApiError`. Method security on.
- `AhmsPermissionEvaluator`: `hasPermission(auth, null, key)` is true when the principal holds the key, full or limited (limited is narrowed by `DataScope`). It remembers the denied key on the request so the audit row can name it.
- `DataScope` (built from a principal): `storeLocations(access)`, `requireStore(location, access)`, `isLimited(key)`, `ownRecordsOnly(key)`, `wardIds()`, `requireWard(ward)`. Rules:
  - READ a store needs level VIEW or FULL. WRITE needs level FULL **and** a full (not limited) grant of the action key. So the plan's "Admin store access is read-only unless the admin also has a store role" falls out of the data: Admin's `store1.*` grants are limited until a store role gives a full grant.
  - A limited grant on `therapy.session.record` or any key the caller marks "own records" is narrowed to rows owned by the user (`ownRecordsOnly`).
  - Nurse wards: a principal carries ward ids; a ward outside the set is refused. **Storage of ward assignment does not exist yet** (no ward table); the loader returns an empty set and a follow-up Jira issue adds the assignment. This is stated in the docs, not hidden.
  - Doctor: no stock and no money keys by default, so every store and payment check refuses. Covered by a test that loads the seeded DOCTOR role.
- `ScopeSql`: turns a `DataScope` into a SQL fragment with bound parameters, e.g. `ScopeSql.storeIn("s.location_code", scope, READ)` gives `s.location_code IN (?, ?)` or `1 = 0` when nothing is allowed; `ScopeSql.ownedBy("t.user_id", scope, key)`. Reports, exports and prints must call it.
- `AccessRefusalAuditor`: writes the audit event on its own transaction (`REQUIRES_NEW`), so the refusal is kept even when the request's transaction rolls back. Action `ACCESS_REFUSED`, entity `api`, details: reason `MISSING_PERMISSION` or `OUTSIDE_SCOPE`, the permission key when known, HTTP method and path. The path has no query string, so no personal data goes into the audit row.
- `GlobalExceptionHandler` gets a handler for `AccessDeniedException` (403, code `FORBIDDEN`, message key `error.http.403`) so method-security refusals use the standard body.
- `AuditLogController` gets `@PreAuthorize("hasPermission(null, 'audit.view')")` and records the signed-in user as the export actor instead of "unauthenticated".
- ArchUnit rule: every public method annotated with a request mapping in `com.zettab.ahms..` must carry `@PreAuthorize` (on the method or the class), or the explicit marker `@PublicEndpoint`. A second test proves the rule fails on a fixture controller without the annotation. A third checks that every permission key written in a `@PreAuthorize` exists in the seeded catalogue, so a typo cannot silently lock everyone out.

## Left to the builder

Names of private helpers, the exact SQL of the principal loader, and test data. Anything that changes a rule above comes back as a question.

## Risks

- Securing `/api/**` before login exists means the API is closed in every environment until AHMS-123 lands. That is intended (secure by default) and is stated in the README note and the CHANGELOG.
- Spring Security 7 on Spring Boot 4.2: method security and `PermissionEvaluator` wiring differ slightly from 6.x; the first test proves the wiring.
