# AHMS-141: role builder and store scope per user

## Decisions (owner, 2026-12-28)
- Store access can be set on a role and on a user; the higher level wins.
- All roles can be created and edited with Full / Limited / None. Admin keeps `role.manage`, `user.manage` and `user.scope.assign` in full.
- A change applies from the user's next request (as AHMS-123 built it), not at the next sign-in.

## Steps
1. `V021`: `core.role_store_scope`; `core.role` gets `can_see`, `cannot_see`, `lock_version`; role names unique ignoring case.
   `R__core_role_scope.sql` seeds the data-scope texts and keeper/admin store access once. verify: `RoleAdminIT`.
2. `PrincipalLoader` takes the higher of user and role store level. verify: `RoleAdminIT`.
3. `/api/v1/admin/roles` (`role.manage`) and `/api/v1/admin/store-scope` (`user.scope.assign`), audited with before and after.
   verify: `RoleAdminIT`, including the negative cases and a user with a new role being limited to it.
4. Screen `/admin/roles` in three languages, saving blocked offline. verify: `RolesPage.test.ts`, `npm run lint`, `npm run build`.
5. Docs and changelog; `./mvnw verify`; security review.

Out of scope: assigning roles to users (AHMS-137).
