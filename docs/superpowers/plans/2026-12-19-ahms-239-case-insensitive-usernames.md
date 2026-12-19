# AHMS-239: Make usernames unique case-insensitively

Jira: https://zettabv2.atlassian.net/browse/AHMS-239 (follow-up from the AHMS-118 security review)

**Goal:** two usernames that differ only by case (`Admin`, `admin`) cannot both be stored in `core.app_user`.

## Decision

- Add `V004__app_user_username_case_insensitive.sql` (V003 is not edited).
- Create a unique index `app_user_username_lower_key` on `lower(username)`, then drop the old case-sensitive constraint `app_user_username_key`. The new index already rejects exact duplicates, so keeping both would be a redundant second index for the same rule.
- Existing data: no migration or repeatable script inserts users, so an empty or seeded (roles and permissions only) database has no conflicts. If a database ever had case-only duplicates, the `CREATE UNIQUE INDEX` fails and the migration stops; nothing is silently merged.
- `lower()` (not `citext`): no new extension, and the column type stays `varchar(100)`, so the existing column test is unchanged.
- `docs/security/` does not describe username rules, so no security doc change. CHANGELOG gets an entry.

## Steps

1. Test first, in `IdentitySchemaIT`: inserting `it-Case` then `it-case` fails with `app_user_username_lower_key`; and the existing exact-duplicate test now expects `app_user_username_lower_key` (same rule, new name) → verify: the new test fails before the migration.
2. Add the V004 migration → verify: `./mvnw -B verify` passes (unit tests locally; integration tests run in CI against PostgreSQL if no local database).
3. Add a test that only one unique rule exists on `username` (the old constraint is gone) → verify: green.
4. CHANGELOG entry under `[Unreleased]` → verify: present.
