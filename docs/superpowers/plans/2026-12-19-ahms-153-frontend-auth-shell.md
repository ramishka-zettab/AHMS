# AHMS-153 Frontend auth shell, permission-driven menu and "No access" page: plan

Task: AHMS-153. Depends on AHMS-83 (frontend skeleton, done), AHMS-126 (permission keys on the server, done) and AHMS-123 (sign-in endpoints, **not built yet**). Owner: M2.

## Decisions (autonomous run, 2026-12-19)
- The backend sign-in does not exist yet, so the client follows `POST /api/v1/auth/login|refresh|logout` as named in AHMS-123, with the session shape written in `docs/api/conventions.md`. AHMS-123 confirms or changes it; the change is then limited to `authApi.ts` and `session.ts`.
- Tokens: access token and password in memory only; refresh token in `sessionStorage` (survives a reload, not a closed tab). The lock flag is also kept there so a reload cannot skip the lock.
- Idle lock: 15 minutes (Q4) unless the session carries `idleTimeoutSeconds`. Unlocking asks for the password again through the normal sign-in call.
- One permission key per menu entry, taken from the seeded catalogue. Module screens are placeholder routes (`PlaceholderPage`) until their module registers the real one.
- Redirect after sign-in accepts same-site paths only.
- Not in scope: a real e2e run (needs the backend and AHMS-123), role dashboards (AHMS-26), search behaviour (AHMS-60), MFA UI.

## Steps (each: step → verify: check)
1. HTTP client refresh on 401 → verify: `client.refresh.test.ts` (one retry, shared refresh, no loop, auth calls skipped).
2. Auth store: login, refresh, restore, logout, lock/unlock → verify: `authStore.test.ts`.
3. Idle timer → verify: `idleLock.test.ts`.
4. Route guard: sign-in redirect, "No access" → verify: `permissionGuard.test.ts`.
5. Login page, lock overlay, user menu, search placeholder, menu from permissions, placeholder routes, role home → verify: `LoginPage.test.ts`, `LockOverlay.test.ts`, `AppShell.test.ts`.
6. A test per seeded role: menu, "No access" on every other screen, home → verify: `roles.test.ts` (grants read from `R__core_role_defaults.sql`).
7. Docs, CHANGELOG, then `npm run lint`, `npm test`, `npm run build`.

## What changed from the plan
- See the end of the PR description for anything found in review.
