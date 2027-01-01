# API conventions

How the AHMS backend talks to clients. Implemented in `backend/src/main/java/com/zettab/ahms/shared/` (AHMS-77).

## Paths and versions
- Business endpoints live under `/api/v1/...`. A breaking change gets a new prefix (`/api/v2`).
- `GET /actuator/health` is the only management endpoint. It answers `{"status":"UP"}` and never shows details.
- OpenAPI JSON: `GET /v3/api-docs` (only `/api/v1/**` is described). Swagger UI is on in local and test, off in staging and production; the OpenAPI JSON itself is also off in production.

## One error shape
Every error, from every endpoint, has this body:

```json
{
  "code": "VALIDATION_FAILED",
  "messageKey": "error.validation",
  "fieldErrors": [ { "field": "name", "messageKey": "validation.NotBlank" } ],
  "traceId": "3f2a9c0d5e1b4c7a8d6e0f1a2b3c4d5e"
}
```

| Field | Meaning |
|---|---|
| `code` | Stable, upper-case, for programs. `VALIDATION_FAILED`, `INTERNAL_ERROR`, or the HTTP status name (`NOT_FOUND`, `METHOD_NOT_ALLOWED` ...). |
| `messageKey` | A key the frontend translates (English, Sinhala, Tamil). The server never sends display text. |
| `fieldErrors` | One entry per invalid input field or request parameter, with its own message key (`validation.<constraint>`, for example `validation.NotBlank`, `validation.Min`; `validation.invalid` when the constraint is unknown). Empty for other errors. Never contains the rejected value. |
| `traceId` | Also sent in the `X-Trace-Id` response header and written on every log line of that request (text logs show `[trace=<id>]`; JSON logs carry a `traceId` field). Quote it when reporting a problem. |

Unexpected errors return `500 INTERNAL_ERROR` with no details. Logs record the exception class and where it was thrown, never its message, because messages can contain personal data.

## Paging
Query parameters `page` (starts at 0, default 0) and `size` (default 20, at most 100; larger values are capped). A negative `page` or a `size` below 1 is a `400 VALIDATION_FAILED` naming the field. Responses use:

```json
{ "items": [], "page": 0, "size": 20, "totalItems": 41, "totalPages": 3 }
```

## Money and time
- Money is LKR with exactly two decimals (`numeric(14,2)` in the database, `Money` in code). A value with more than two decimals is rejected, never rounded silently.
- Time is UTC on the wire and in the database (`timestamptz`). Code asks the injected `Clock` for "now"; it never calls `Instant.now()` directly, so tests can fix the time.

## Sign-in contract
Built in AHMS-123; rules, errors and the password reset calls are in [auth.md](auth.md). The client is `frontend/src/core/auth/authApi.ts`.

| Call | Body | Answer |
|---|---|---|
| `POST /api/v1/auth/login` | `{ "username", "password" }` | a session (below); wrong credentials `401` in the standard error shape |
| `POST /api/v1/auth/refresh` | `{ "refreshToken" }` | a new session with a rotated refresh token; `401` when it is unknown, already used, or its session is idle, ended or older than `security.session_max_length` |
| `POST /api/v1/auth/lock` | `{ "refreshToken", "waitingRoom"? }` | `204`; locks the session ([rules](auth.md#rules)) |
| `POST /api/v1/auth/logout` | `{ "refreshToken" }` | `204`; ends the session |

A session is `{ "accessToken", "refreshToken", "user": { "id", "username", "displayName", "roles": [{ "code", "name" }], "permissions": ["patient.view", ...], "limitedPermissions": [...], "idleTimeoutSeconds", "mfaRequired" }, "lock", "sessionSecondsLeft" }`. `sessionSecondsLeft` is how long until the sign-in ends whatever the use; the app then shows the lock screen, so typed work stays. `lock` is `null`, or `LOCKED` or `DISPLAY` for a locked session, whose access token is refused (`DISPLAY`: except for the waiting-room screen). `permissions` are the permission keys the user holds through all roles; `limitedPermissions` (added by AHMS-139) are those of them held only in the limited form, so that a screen can hide what the server gives to a full grant alone; `idleTimeoutSeconds` is the idle-lock setting (`security.idle_timeout`). Calls send `Authorization: Bearer <accessToken>`; on a `401` the client refreshes once and retries. The access token and password are held in memory only; the refresh token is kept in `sessionStorage`.

## Configuration
Database settings come from the environment only (`DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USER`, `DB_PASSWORD`). Profiles: `local` (reads the repo-root `.env`), `test`, `staging`, `prod`.
