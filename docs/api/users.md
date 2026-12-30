# User administration API (AHMS-137)

Code: `com.zettab.ahms.identity.UserAdminService`, screen `/admin/users`, tables in `V022`. All calls need `user.manage`; adding a user and changing roles also need `user.scope.assign`.
Errors use the shape in [conventions](conventions.md). Users are never deleted.

| Call | Body | Answer |
|---|---|---|
| `GET /api/v1/admin/users?role=<id>&status=<status>&page&size` | none | page of users |
| `GET /api/v1/admin/users/summary` | none | `{ active, total, disabled, admins, twoStepPercent }` |
| `GET /api/v1/admin/users/roles` | none | roles to choose from; `restricted` ones need `role.manage` |
| `POST /api/v1/admin/users` | `{ name, email, roleIds }` | `201 { user, link: { token, expiresAt } }` |
| `PUT /api/v1/admin/users/{id}/roles` | `{ roleIds, reason }` | user; `409` if disabled |
| `POST /api/v1/admin/users/{id}/disable` | `{ reason }` (code of `user_disable_reason`) | user; `409` if already disabled |
| `POST /api/v1/admin/users/{id}/enable` | none | `{ user, link }`; `409` if not disabled |
| `POST /api/v1/admin/users/{id}/password-reset` | none | see [auth.md](auth.md) |

`status` is `ACTIVE`, `INVITED` (no password yet), `LOCKED` or `DISABLED`. A user is
`{ id, displayName, username, email, status, mfaEnabled, lastSignInAt, disabledReason, roles: [{ id, code, name }] }`.

## Rules

- **Sign-in name.** A new user signs in with the work email (stored in lower case). Older accounts keep their username.
- **Name** 4 to 200 characters; **email** unique, at most 100; at least one role; a role-change **reason** of 4 to 200.
- **Link.** No email is sent yet (AHMS-259): the admin copies the one-time link and gives it to the user. It lasts
  `security.reset_link_validity` (30 minutes by default); "Reset password" makes a new one. Whoever holds it can set the
  password.
- **Who manages roles.** Giving a role that holds `role.manage`, or changing roles of, disabling, enabling or resetting a
  user who has one, needs `role.manage` (`403`), as does changing your own roles. [Changing the wards](ward-assignment.md) of a user who holds `role.manage` also needs it (changing your own wards adds no rule of its own), and so does changing their [store access](roles.md).
  With `user.manage` and `user.scope.assign`, any other role can be given to other users.
- **Checked again.** Changes to users, their wards and their store access take turns. A caller who lost the needed
  permission, or was disabled, while their request waited is refused (`403`, nothing changed).
- **Links are cancelled** when a user's roles change or they are disabled, both the links for them and the ones they made;
  also when a role gains or loses `role.manage`, `user.manage` or `user.scope.assign`.
- **Promoting an account.** A link that was **already used** is not undone: whoever used it knows the password. Before
  giving someone's account more access, if another person made their link, press "Reset password" and hand over a new one
  yourself (AHMS-259 removes this).
- **Disable** ends the user's sessions and open links at once. **Enable** removes the old password and makes a new link.
- **Guards** (`400` field errors): `CannotDisableSelf`; `LastAdmin` when no other administrator could sign in, that is,
  no other `ADMIN` user is `ACTIVE` with a password; `EmailTaken`, `Unchanged`, `UnknownCode`, `TooShort`.
- **Counts.** `active` is `ACTIVE` with a password; `admins` are `ACTIVE` users with a password who hold the `ADMIN` role; `twoStepPercent` is of the
  active users, and stays 0 until the second sign-in step is built (M14).

## Audit

Entity `user`: `USER_ADDED` (`roles`), `USER_ROLES_CHANGED` (`before`, `after`, `changeId`), `USER_DISABLED` (`reason`,
`sessionsEnded`), `USER_ENABLED`, and `PASSWORD_RESET_LINK_CREATED`. Role ids and codes only: the typed role-change
reason is in `core.user_role_change`, which cannot be changed or deleted.
