# Ward assignment API

AHMS-241. Lets an admin say which wards a user belongs to. The nurse data scope ("own ward only", see [data-scope](../security/data-scope.md#ward-assignment)) reads these rows at sign-in. All routes need the `user.manage` permission, are refused with 403 without it, and are under `/api/v1/admin/users/{userId}/wards`.

Adding or removing a ward of a user who holds `role.manage` also needs `role.manage` (403, nothing changed), as other [changes to that user](users.md#rules) do (AHMS-261). Reading the list does not.

| Method and path | Does | Success | Errors |
|---|---|---|---|
| `GET /api/v1/admin/users/{userId}/wards` | The user's ward codes, alphabetical, as a JSON array of text | 200 | 404 no such user |
| `POST /api/v1/admin/users/{userId}/wards` body `{"wardCode":"WARD_A"}` | Assigns a ward | 201, no body | 400 bad code, 404 no such user, 409 already assigned |
| `DELETE /api/v1/admin/users/{userId}/wards/{wardCode}` | Removes the assignment | 204 | 400 bad code, 404 no such user or not assigned |

A ward code is 1 to 50 characters: upper-case letters, digits and `_`, starting with a letter or digit. Use the code of a ward set up on `/admin/wards` ([beds](beds.md)). The code is not checked against that list yet, and there is no foreign key.

A change applies from the user's **next request**: the principal (`PrincipalLoader`) is built for every request (AHMS-123).

## Audit

Each add or remove writes one audit row in the same transaction: action `USER_WARD_ADDED` or `USER_WARD_REMOVED`, entity `user_ward`, entity id the user id, details `{"ward": "<code>"}`, and `before_hash` and `after_hash`. The hashes are SHA-256 (lowercase hex) of the user's sorted ward codes, each followed by a newline, before and after the change, so a row's `after_hash` equals the next row's `before_hash` for the same user. A refused or failed request writes no audit row (a refusal writes the usual `ACCESS_REFUSED` row). No names or other personal data are stored. The user row is locked during a change, so two admins editing the same user cannot record the same "before".
