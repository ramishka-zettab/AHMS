# AHMS-257: make the idle lock hold on the server

**Problem.** The lock lived in the browser only, so a reload renewed the session and the lock could be removed there.

**Design.**
- `core.auth_session.lock_state` (`V025`): null, `LOCKED` or `DISPLAY`. Never lifted or changed.
- `POST /api/v1/auth/lock {refreshToken, waitingRoom}`. The refresh token is the credential, as for logout.
- Unlock stays a password sign-in: new session, old one ended.
- `LOCKED` authenticates no request; `DISPLAY` only `GET /api/v1/opd/queue/display`.
- Refresh still answers, with `lock`, so a reloaded page shows the lock screen. It does not move `last_seen_at` for
  `LOCKED`.
- The browser sends the lock when it locks, and again when the server does not report it.

**Steps.**
1. Failing `SessionLockIT` → verify: fails without the endpoint.
2. Migration, service, controller, authenticator, security config → verify: `./mvnw verify`.
3. Failing store and waiting-room tests → verify: fail.
4. Store, API, waiting-room screen → verify: `npm run lint`, `npm test`, `npm run build`.
5. API, database and changelog docs.

**Not covered.** Reloading a page before the lock comes up still renews the session.

## What changed from the plan

- A page opened while locked (reload, browser Back, leaving the waiting-room screen) could not load its data and stayed
  empty after the unlock. It is now opened only after the unlock: `pageHeld` in the auth store, set on restore and by a
  `router.afterEach` hook, honoured by `AppShell.vue`. The page already open under an idle lock stays.
- The migration is `V025`, because AHMS-28 took `V023` and AHMS-72 took `V024` first.
