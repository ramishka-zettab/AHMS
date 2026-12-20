---
name: ahms-db-migration
description: Use when changing the AHMS database in any way: a new table, column, constraint, index, trigger, seed or reference data, a Flyway script, or a request to fix or edit an existing migration
---

# AHMS database migration

PostgreSQL is changed by Flyway scripts only; Hibernate only validates (`ddl-auto=validate`). The rules here summarise [docs/database.md](../../../docs/database.md) (sections 1 and 4, the authority); if the two disagree, database.md wins and this file gets fixed. Scripts live in `backend/src/main/resources/db/migration`.

## Hard rules

1. **Never edit an applied migration.** A script that is on `dev`, or that has run on any shared or real database, is frozen: not the SQL, not a comment, not whitespace (Flyway checksums the whole file and the next start fails with a validation error). That includes `V002` and every other `V` script already merged. A mistake is fixed by a **new** script that corrects it (`V004` corrects `V003`). A request to "just edit V002" gets this answer, then the new script. Scripts only on your own unmerged branch, never run against a shared database, may still be changed; rebuild your local database with `scripts/reset-db --yes` afterwards.
2. **One schema, one owner.** A script creates and changes objects in its own module's schema only. Schemas are created in `V001` only. A foreign key to another schema is allowed only when the referenced table already exists in an earlier script (`core.app_user`); otherwise use a plain code column with a comment, as `core.user_ward.ward_code` does.
3. **No invented data.** Prices, tax rates, limits and thresholds are settings rows, and prototype values are never copied into a script. Seeds that the hospital has not approved say "proposed" in a comment.
4. **Rules go in the database.** What PostgreSQL can enforce is a constraint or trigger, plus a test that proves it. A service check alone is not enough for the [domain rules](../ahms-domain-rules/SKILL.md).

## Pick the number (every time)

Migration numbers move fast, so look just before you write:

```bash
git fetch origin
git ls-tree --name-only origin/dev backend/src/main/resources/db/migration/ | grep '/V' | sort | tail -3
```

Take the highest `V` number plus one, in three digits. Again before opening the PR and after every rebase: if another branch took your number, renumber your script (allowed, it is unmerged) and update the number mentioned in comments. After merge a number never changes. Never leave gaps on purpose.

## Naming

| Kind | Pattern | Example |
|---|---|---|
| Versioned | `V<NNN>__<snake_case_description>.sql`, one concern per script; naming the schema in the description helps but is not required (`V008__user_ward_assignment.sql`) | `V012__patient_duplicate.sql` |
| Repeatable | `R__<schema>_<what>.sql` (schema prefix required), for reference data re-applied when the file changes | `R__core_permission_catalogue.sql` |

- Header comment on line 1: the Jira key and why (`-- Duplicate detection (AHMS-56): ...`). Say what the script never does if that matters ("never changes or merges a patient").
- A repeatable script never deletes a row and never holds demo data. Seeds an admin can change (role grants, reference data, settings, rules) insert only what is missing (`ON CONFLICT DO NOTHING`), so admin changes survive. A fixed catalogue such as the permission list may refresh its descriptions (`ON CONFLICT ... DO UPDATE`).

## Conventions

| Topic | Rule |
|---|---|
| Names | `snake_case`, singular tables (`app_user`), no reserved words |
| Key | `id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY` (the plan says UUID; that is open, AHMS-242, so follow what is built). Join tables use a composite key |
| Readable numbers | Separate `NOT NULL UNIQUE` column from the number sequence service, never the key |
| Money, quantity | `numeric(14,2)` money, `numeric(12,3)` quantity; never `float` or `double precision`. Stock in the base unit |
| Time | `timestamptz`; `created_at timestamptz NOT NULL DEFAULT now()` where creation matters; clinical rows also carry `event_at` and `entered_at` |
| Status | `varchar` plus a named `CHECK`, not a PostgreSQL `enum`. An admin-editable list is a reference-data table, never a `CHECK` |
| Language text | `label_en` required, `label_si` and `label_ta` nullable |
| Concurrency | Editable rows get `lock_version bigint NOT NULL DEFAULT 0` |

## Required constraints

- Every relationship inside a schema is a declared foreign key; a foreign key column that is not the first column of a key is indexed (`<table>_<column>_idx`). No cascade except on join tables.
- `NOT NULL` unless a missing value means something. Named `CHECK` for ranges, non-blank text and states: `<table>_<what>` (`app_user_status`); unique index `<table>_<column>_key`.
- History that must not change gets a trigger that refuses `UPDATE` and `DELETE` (see `core.number_sequence_protect`, `audit.audit_event`). Finalised invoices, payments and clinical notes are never edited; corrections are new rows.
- A script that can fail on existing data (a new unique index, a new `NOT NULL`) says so in its header and stops; it never merges or drops data silently (`V004`).

## The migration test

Every script that adds a rule gets an `*IT` in the module's test package, extending `PostgresIntegrationTest`, with synthetic data:

- one test per constraint that inserts a bad row and asserts the failure names the constraint (`hasMessageContaining("duplicate_rule_value_not_negative")`);
- one test for each trigger (update refused, delete refused);
- a seeded row check for any `R__` script;
- inside `TransactionTemplate` with `setRollbackOnly()` so tests leave no rows (see `DuplicateSchemaIT`).

A fresh clone must migrate an empty database to a working state: `cd backend && ./mvnw verify` (Testcontainers needs Docker; without it set `AHMS_TEST_DB_URL`, `AHMS_TEST_DB_USER`, `AHMS_TEST_DB_PASSWORD` to an empty `*_test` database). Skipped integration tests have not run: say so in the PR.

A new script `V0NN__ipd_room_cleaning.sql` is shown in [../ahms-backend-module/worked-example.md](../ahms-backend-module/worked-example.md).

## Same PR

`CHANGELOG.md` entry; `docs/database.md` updated (the schema's ER diagram, and the integrity-rule row in section 3 that this script now enforces); `docs/modules/<module>.md` if one exists. Migrations on a shared or production database are a human decision (CLAUDE.md, Human in charge).

## Red flags

| Thought | Reality |
|---|---|
| "It's only a comment / typo in V0NN" | Still a checksum change; Flyway refuses to start. New script |
| "Nobody has run it yet" | If it is on `dev`, assume somebody has |
| "I'll drop and recreate the table in the old script" | Same as editing it. `V0NN+1` does `ALTER` |
| "A CHECK list is quicker than a lookup table" | Admin-editable values live in tables |
| "I'll seed the prototype's prices to make the demo work" | Invented values never go in scripts |
| "The service validates it, no constraint needed" | The database is the last line for the domain rules |
