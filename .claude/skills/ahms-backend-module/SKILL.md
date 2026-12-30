---
name: ahms-backend-module
description: Use when adding or changing a backend module, REST endpoint, controller, service, DTO or request validation in the AHMS Spring Boot backend
---

# AHMS backend module

Every module handles authorisation, data scope, audit, validation and errors the same way. This skill is the checklist; the code to copy is in [worked-example.md](worked-example.md) (it compiles and passes `EndpointGuardArchTest`). Sources: `CLAUDE.md` (Security, No hard-coding), [docs/api/conventions.md](../../../docs/api/conventions.md), [docs/security/data-scope.md](../../../docs/security/data-scope.md), [docs/testing/negative-test-template.md](../../../docs/testing/negative-test-template.md).

## Hard rules

1. **No endpoint without a permission check.** Every `@RestController` method (or its class) carries `@PreAuthorize("hasPermission(null, '<key>')")`: exactly one key, nothing else in the expression. `EndpointGuardArchTest` fails the build otherwise, and `permitAll()`, `or` branches and role names are rejected too. The one exception, approved for AHMS-258: a method that acts only on the caller's own account may carry `@SignedInEndpoint` instead. Using it elsewhere is a human decision.
2. **No permission key yet?** Add it to `R__core_permission_catalogue.sql` (and the default roles in `R__core_role_defaults.sql`, and the table in `docs/security/rbac-permissions.md`). `PermissionKeysExistIT` fails on a mistyped key, and a new key also changes the expected key list and count in `IdentitySchemaIT` and the seed-reading frontend role tests (`frontend/src/test/roleGrants.ts`), so update those in the same PR. Never skip the check "for now", never use `@PublicEndpoint` to get around a missing key.
3. **`@PublicEndpoint` is a human decision.** It also needs an entry in `SecurityConfig`. Today only `ReferenceDataController`, `SyncUploadController`, `SyncPullController` and the sign-in endpoints (`AuthController`, approved for AHMS-123) use it. If a task seems to need another, say so and ask; do not add it on your own.
4. **Scope is enforced on the server**, in the query, not in the screen. Hiding a menu item is not security.
5. **Hospital rules still apply.** Money, stock, clinical notes and beds also follow `ahms-domain-rules`; load it when the module touches them.

If a request says "no auth for now", "internal only", "the UI hides it" or "just for the demo", the answer is still rule 1: add the endpoint with its key, and say what you did.

## Package layout

Package root `com.zettab.ahms`, one package per module (`numbering`, `refdata`, `sync`, `billing`, `patient`, `identity`, `audit`, `security`). A sub-feature may have its own sub-package (`patient.duplicate`). Cross-cutting code lives in `shared` (`error`, `paging`, `money`, `time`, `trace`).

| Class | Rule |
|---|---|
| `<Thing>Controller` | `@RestController`, path `/api/v1/<module>/...`, package-private constructor. Thin: bind, call the service, return a DTO. No SQL, no business rules |
| `<Thing>Service` | `@Service`, public class, package-private constructor. Owns `@Transactional`, the rules, audit and scope |
| `<Thing>Request` / `<Thing>View` | Java `record` DTOs. Never return a table row or entity. Bean Validation on requests |
| `<Thing>NotFoundException` / `...ConflictException` | `@ResponseStatus(NOT_FOUND / CONFLICT)`; message names the reason, never ids, amounts or personal data |
| Data access | `JdbcTemplate` with `?` parameters (the pattern in `numbering`, `refdata`, `sync`, `billing`). Flyway owns the schema; Hibernate only validates it |

- A module never reads another module's tables or repositories; it calls that module's service. Review checks this; no automatic rule does yet.
- Time comes from the injected `Clock`, never `Instant.now()`. Money is `shared.money.Money` (two decimals, never `double`).
- JSON uses Jackson 3: imports are `tools.jackson.*`, not `com.fasterxml.jackson.*` (annotations stay in `com.fasterxml.jackson.annotation`).
- Values an admin may change (prices, limits, lists, reasons) are read from the database at runtime, never constants (see [No hard-coding](../../../CLAUDE.md#no-hard-coding)).

## Endpoint checklist

Copy this into the PR description for each new endpoint and tick it.

| # | Check | How |
|---|---|---|
| 1 | **Permission key** | `@PreAuthorize("hasPermission(null, '<key>')")`; key exists in `core.permission` |
| 2 | **Scope filter** | Reads: filter in SQL with `ScopeSql` (`storeIn`, `ownedBy`) or bound ward codes from `DataScope.wardIds()`; an empty scope returns no rows, never all. Writes: `DataScope.requireStore` / `requireWard` before changing anything. A row outside the scope answers 404 or 403, never its data |
| 3 | **Validation** | `@Valid @RequestBody` with `@NotBlank`, `@Size`, `@Min`; paths and params checked; rules Bean Validation cannot express throw `InvalidInputException(List<FieldIssue>)`. Error bodies never carry the rejected value |
| 4 | **Audit** | Every create, change, void, decision and view of sensitive data calls `AuditService.record(new AuditEvent(...))` inside the same `@Transactional` method. Details hold ids and codes only, never names, contact data or clinical text (audit rows can never be changed) |
| 5 | **Error shape** | Throw exceptions, never build error bodies. `GlobalExceptionHandler` makes the one shape `{code, messageKey, fieldErrors, traceId}`; the server sends message keys, not display text; 500s carry no details |
| 6 | **DTO** | Records in and out; list endpoints return `PageResult<T>` with `PageQuery.of(page, size)` (default 20, max 100) |
| 7 | **OpenAPI** | springdoc builds `/v3/api-docs` from the controller, so return a typed DTO (not `Map` or `Object`), name path and parameter types, and use `@ResponseStatus` for 201. The paths are `/api/v1/**`; a breaking change needs `/api/v2` |
| 8 | **Idempotency / offline** | A write that an offline computer can queue carries an idempotency key; see `ChargeService.emit` and the sync upload. Declare the offline mode in the PR |
| 9 | **Negative tests** | Not signed in is 401, missing key is 403 (and one `ACCESS_REFUSED` audit row), outside scope is 403 or no rows. Plus a validation 400 and the happy path |
| 10 | **Docs** | `CHANGELOG.md` entry; an API page in `docs/api/` or a module page in `docs/modules/` when the contract is new |

## Tests

- Unit tests are `*Test` (no database). Integration tests are `*IT` and extend `PostgresIntegrationTest` (whole app, real PostgreSQL). Sign in from a test with the `X-Test-User`, `X-Test-Grants` (`key:F` or `key:L`), `X-Test-Stores` and `X-Test-Wards` headers, using keys, never role names.
- Test first (`superpowers:test-driven-development`): the failing negative tests, then the endpoint.
- Synthetic data only. A test that is skipped (no Docker or `AHMS_TEST_DB_URL`) has not run: say so, do not report it as passing.
- Run: `cd backend && ./mvnw verify`. A change to auth, permissions or personal data also needs `/security-review`.

## Common mistakes

| Mistake | Fix |
|---|---|
| Permission only checked in the Vue menu | Add the `@PreAuthorize`; the frontend is a convenience |
| `findAll()` then filtering in Java | Filter in SQL with bound parameters so totals and pages are right |
| Returning 403 for another ward's row | Return 404 so existence is not revealed (as the worked example's `CleaningService.get` does) |
| Catching an exception to return a custom body | Throw; let `GlobalExceptionHandler` shape it |
| Personal data in a log line, error message or audit `details` | Ids and codes only |
| Table or column change in a service PR | Schema changes are a Flyway script: load `ahms-db-migration` |
