# Sign-in API (AHMS-123)

Code: `com.zettab.ahms.identity.auth`, tables in `V020`, screens `/login`, `/reset-password` and the lock overlay. The session shape is in
[conventions](conventions.md#sign-in-contract). Rules come from the `security.*` settings ([M01](../modules/M01-identity.md)).

## Calls

| Call | Who | Body | Answer |
|---|---|---|---|
| `POST /api/v1/auth/login` | anyone | `{ "username", "password" }` | `200` session; `401` refused; `400` blank or too long |
| `POST /api/v1/auth/refresh` | anyone | `{ "refreshToken" }` | `200` session with a new refresh token; `401` |
| `POST /api/v1/auth/lock` | anyone | `{ "refreshToken", "waitingRoom"? }` | `204`, also for an unknown token |
| `POST /api/v1/auth/logout` | anyone | `{ "refreshToken" }` | `204`, also for an unknown token |
| `POST /api/v1/auth/password-reset` | anyone with a link | `{ "token", "newPassword" }` | `204`; `400` with a field error |
| `POST /api/v1/admin/users/{userId}/password-reset` | `user.manage` | none | `201 { "token", "expiresAt" }`; `404` unknown; `409` disabled user; `403` for a user who holds `role.manage` when the caller does not |
| `POST /api/v1/account/password` | any signed-in user (`@SignedInEndpoint`, own account only) | `{ "currentPassword", "newPassword" }` | `204`; `400` with a field error; `401` not signed in |

Reset field errors: `token` `validation.ResetLinkInvalid` (unknown, used, replaced or expired); `newPassword` `validation.PasswordTooShort`,
`validation.Size` (over 200) or `validation.NotBlank`. A refused password does not use up the link.

## Rules

- **Passwords** are stored as Argon2id hashes, tokens as SHA-256. The minimum length counts characters; spaces are kept as typed.
- **One answer for every refused sign-in** (unknown user, wrong password, locked, disabled), taking the same time.
- **Session.** Each request checks the access token (JWT, HS256, user and session id only), that the session is live and the user `ACTIVE`,
  and reads the grants again. Sign-out, disabling a user and role changes therefore apply at the next request.
- **Idle.** A session with no contact for longer than `security.idle_timeout` is refused. While the user is active, the browser renews it
  once a third of that time has passed, so typing a long form keeps it alive.
- **Maximum length.** A session older than `security.session_max_length` is refused, however much it is used, so a copied refresh token cannot
  be renewed for ever. The user signs in again: the app shows the lock screen, which keeps typed work. This includes the waiting-room screen
  below, which goes to sign-in.
- **Lock.** When the idle lock comes up the browser calls `lock`, and the server then refuses every request of that session. A lock is never
  lifted or changed: unlocking is a normal sign-in, which makes a new session and ends the old one. A locked session can still be renewed, so a
  reloaded page can show the lock screen (`lock` in the answer), but the renewal does not count as contact and the session times out.
- **Waiting-room screen.** `/queue/display` locks with `waitingRoom: true`. That session may only `GET /api/v1/opd/queue/display`, which keeps it
  alive while the screen is on, up to the maximum length.
- **Screens that poll.** Any accepted request counts as contact, so a screen that reloads its data must stop while locked (the queue board does).
- **Limits of the lock.** The browser starts it. Before it does, reloading the page renews the session, like any other activity. If the server
  cannot be reached when the screen locks, the browser sends the lock again at the next renewal or reload; until then the server does not know
  about it, and removing the lock in the browser and reloading gets in while the session is still live.
- **Registered computers (AHMS-156).** A page reload there comes back locked, on the server too, because the key to the local data left memory with the
  page (the waiting-room screen gets its own kind of lock). An online
  sign-in or unlock also opens that user's local store; a password changed elsewhere then asks for the previous one once.
- **Without the server (AHMS-156).** See [Signing in without the server](#signing-in-without-the-server).
- **Refresh tokens work once.** One that comes back after being replaced was copied, so the whole session ends. Side effect: a duplicated
  browser tab copies the token and both tabs are signed out. Sign in separately in a second tab. The same happens when the answer to a renewal is lost,
  for example by reloading the page at that moment: sign in again.
- **Lockout.** `security.lockout_attempts` wrong passwords in a row set the user to `LOCKED`. **While the setting is empty nobody is locked and
  guessing is not limited: set it before go-live.** The server setup also limits sign-in and
  password-reset calls per address at the proxy (`LOGIN_RATE`, `LOGIN_BURST`); that does not replace the lockout.
- **Two-step sign-in.** `security.mfa` is read at sign-in and reported as `mfaRequired`, but there is no second step yet, so it does not stop anyone.
- **Own password (AHMS-258).** The signed-in user gives the current password and a new one (screen `/account/password`, from the user
  menu). Field errors: `currentPassword` `validation.CurrentPasswordWrong` or `validation.Size`; `newPassword` as for a reset. The
  session used stays; the user's other sessions and any open reset link end. A wrong current password counts towards the lockout below.
  On a registered computer the local store moves to the new password at once.
- **Reset link.** An admin with `user.manage` creates it and hands over `https://<site>/reset-password#token=<token>`. The part after `#` is not sent to a
  server. A new link cancels the earlier one. Using it sets the password, unlocks a locked account and ends all the user's sessions. The
  button is on the [users screen](users.md); sending by email is AHMS-259.
- **Who can use a link.** Until links are emailed, the admin who makes one sees it and could use it to become that user, for example to approve
  their own clinical setting. An admin can already give themselves any role, so this is not blocked; it is recorded. A `PASSWORD_RESET` row with a
  `linkCreatedBy` that the user does not recognise is a reason to look. Sending the link only to the user removes this (AHMS-259).

## Signing in without the server

Only on a [registered computer](../modules/sync-device.md), and only for a user who has signed in online there before. No server call is involved.

- **When.** Sign-in or unlock got no answer: a network error, a 5xx, nothing within 15 seconds, or a success that is not a session (a captive
  portal). **Never** after a `401` or any other refusal.
- **How.** The password is right when it opens that user's local store. The name, roles, permissions and idle time come from the copy kept
  there, encrypted, since the last online sign-in or renewal.
- **What the session is.** It has no tokens, so the server sees nothing and nothing uploads. The tokens of an earlier session in the tab are
  dropped, and a sign-out is sent for them in case the server can hear it. Permissions still guard the screens, the idle lock comes up, unlocking
  works the same way, and sign-out works. A reload ends it: sign in again.
- **Connection back.** The app asks `GET /api/v1/auth/probe` (no token, no such endpoint, so a reachable server answers `401`) on the browser's
  `online` event and on a timer (15 seconds, doubling to 5 minutes while unlocks stay offline). Once it gets a refusal (400 to 499), the screen locks
  and keeps the open work (a success is someone else answering); the password then starts a server session and the queue uploads.
- **Limits.** A user disabled, or whose permissions changed, since their last contact can still sign in offline with what was cached, and after a
  password change the old one still opens the store until an online sign-in with the new one. Nothing entered is accepted by the server without a
  server session. There is no time limit (Q3) and no lockout: guessing is only slowed by the key derivation.

## First administrator and recovery

Set `FIRST_ADMIN_USERNAME` and `FIRST_ADMIN_PASSWORD` and start the backend. An administrator is created only while no user has the ADMIN role.
Remove both values after the first sign-in.

If the **only** administrator is locked, nobody can create a link. Someone with database access then runs, for that username:

```sql
UPDATE core.app_user SET status = 'ACTIVE' WHERE lower(username) = lower('<username>') AND status = 'LOCKED';
UPDATE core.user_credential SET failed_attempts = 0
 WHERE user_id = (SELECT id FROM core.app_user WHERE lower(username) = lower('<username>'));
```

Without the second statement the next wrong password locks the account again. This is not audited, so record it. Keep at least two administrators.

## Audit

Entity `user`, entity id the user, with the caller's address. Never a password, token or typed username.

| Action | Actor | Details |
|---|---|---|
| `LOGIN_SUCCEEDED` | the user | `session`; `mfa=REQUIRED_NOT_SET_UP` when it applies |
| `LOGIN_FAILED` | the user, or `unknown` | `reason`: `UNKNOWN_USER`, `WRONG_PASSWORD`, `LOCKED`, `DISABLED`, `NO_PASSWORD`, `CHANGED_DURING_SIGN_IN` |
| `USER_LOCKED` | the user | `failedAttempts` |
| `LOGOUT` | the user | `session` |
| `SESSION_REVOKED` | the user | `session` (a used refresh token came back) |
| `PASSWORD_RESET_LINK_CREATED` | the admin | `resetId` |
| `PASSWORD_CHANGED` | the user | `sessionsEnded` |
| `PASSWORD_CHANGE_FAILED` | the user | `reason`: `WRONG_PASSWORD` |
| `PASSWORD_RESET` | the user | `resetId`, `linkCreatedBy`, `unlocked`, `sessionsEnded` |
| `FIRST_ADMIN_CREATED` | `system` | none |

## Not built yet

Email (AHMS-259), the second sign-in step (M14).
