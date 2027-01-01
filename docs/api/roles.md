# Roles and store access (AHMS-141)

Code: `com.zettab.ahms.identity`, screen `/admin/roles`. Errors use the [standard shape](conventions.md).

| Call | Needs | What it does |
|---|---|---|
| `GET /api/v1/admin/roles` | `role.manage` | every role with `grants`, `stores`, `canSee`, `cannotSee`, `lockVersion` |
| `GET /api/v1/admin/roles/permissions` | `role.manage` | the permission catalogue: `key`, `description`, `area`, `limitable` |
| `POST /api/v1/admin/roles` | `role.manage` | creates a role; 201 |
| `PUT /api/v1/admin/roles/{id}` | `role.manage` | replaces name, grants and stores |
| `GET /api/v1/admin/store-scope?page&size` | `user.scope.assign` | users with their `own` and `fromRoles` store levels |
| `PATCH /api/v1/admin/store-scope/{userId}` | `user.scope.assign` | sets the user's own level for the stores named, body `{"stores":{"S1":"VIEW"}}`; others stay; for a user who holds `role.manage` the caller needs it too (403, nothing changed) |

Role body: `{"name":"...","grants":{"audit.view":"FULL"},"stores":{"S1":"VIEW"},"lockVersion":0}`.

- Name 3 to 100 characters, unique ignoring case (400, `validation.NameTaken` or `validation.TooShort`). At least one grant; `FULL` or `LIMITED`. A permission or store left out is not granted. `LIMITED` only for a key whose `limitable` is true, or one the role already holds as `LIMITED` (400, `validation.LimitedNotAllowed`).
- Stores are `S1` and `S2`; levels `NONE`, `VIEW`, `FULL`. A user's level is the higher of their own and their roles'.
- A stale `lockVersion` is refused with 409.
- Creating and editing roles take turns with user changes. A caller who lost `role.manage`, or was disabled, while waiting is refused (`403`).
- The `ADMIN` role must keep `role.manage`, `user.manage` and `user.scope.assign` in full (400, `validation.AdminMustKeep`).
- Roles cannot be deleted. Changes apply at each user's next request.
- `role.manage` can grant any permission, also to the holder's own role. Give it only to administrators.
- Audit: `ROLE_CREATED`, `ROLE_CHANGED`, `STORE_SCOPE_CHANGED`, with `before` and `after` in the details. Role names are not logged; `renamed` says whether the name changed.
