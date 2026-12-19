# AHMS-118: Identity schema, permission catalogue and default roles

Jira: [AHMS-118](https://zettabv2.atlassian.net/browse/AHMS-118). Source: [PLAN] "Permissions" (permission matrix and "Data scope" table) and "Users" (role cards), read from the system plan artifact on 2026-12-19. Decisions: Q5 (owner approved building on it, 2026-12-19), Q6 (answered: Admin).

**Goal:** the `core` schema holds users, roles, permissions and per-user store scope. The permission catalogue and the nine default R1 roles are seeded from the [PLAN], and admin can change the role grants afterwards.

**Done when:** tables and seeds migrate on an empty database; every permission key is documented with its default roles and scope rule; one user can hold several roles.

## Scope decision (owner answer "c", needs-human 2026-12-19)

The [V10] prototype cannot be read by unattended runs. The owner chose to build now with the [PLAN] keys, the [PLAN] matrix and the [PLAN] data scope only. Adding the [V10] role-builder keys is a follow-up Jira issue linked to AHMS-118. No key or default beyond the [PLAN] is invented.

## Decisions

- **Keys** are exactly the Jira step 2 list. `store1.*` and `store2.*` are expanded to the four actions the [PLAN] matrix names for them: `view`, `receive`, `issue`, `count` (47 keys in total).
- [PLAN] matrix rows that name keys outside the Jira list are **not** seeded and are listed in the doc as "not in the R1 catalogue": `patient.update`, `bed.transfer`, `consultation.create` / `finalize` / `amend` (the plan says "if the hospital keeps it"; Q17 says the doctor only views), `assessment.record`, `queue`. They fold into the nearest seeded key where the matrix combines them on one row (`patient.create / update` → `patient.create`, `bed.allocate / transfer` → `bed.allocate`, `appointment.manage, queue` → `appointment.manage`).
- `settings.edit` has no matrix row. The [PLAN] Admin role card says Admin does "users, roles, permissions, settings", so its only default is Admin (full).
- The matrix has two grant levels: ● full and ◐ limited. `core.role_permission.limited` (boolean) stores which. What "limited" means for each role is the data-scope rule in `docs/security/data-scope.md`; enforcement is AHMS-126.
- Matrix applied literally, including Admin ◐ on `store1.*`, `store2.*`, `recipe.manage`, `production.record` (limited: read-only store access, per the issue note).
- **Seeding without overwriting admin changes:** the catalogue is a repeatable migration (`R__core_permission_catalogue.sql`) that upserts key, description and area and never deletes. Default roles and grants are a second repeatable (`R__core_role_defaults.sql`, runs after the catalogue by name order) that inserts a role only if its code is missing, and inserts the default grants only for roles created in that same run. So a grant an admin removed is never put back, and a role added to the file later still gets its defaults.
- `user_store_scope.location_code` is text with no foreign key yet: stock locations arrive with the stock engine module.
- Role names are English labels; translation of role names is out of scope.

## Default matrix (from [PLAN])

Columns: Admin (ADMIN), Receptionist (RECEPTION), Doctor (DOCTOR), Nurse (NURSE), Therapist (THERAPIST), Pharmacist (PHARMACIST), Cashier (CASHIER), Head Office store keeper (STORE1_KEEPER), Manufacturing store keeper (STORE2_KEEPER). F = full (●), L = limited (◐), blank = none.

| Key | ADMIN | RECEPTION | DOCTOR | NURSE | THERAPIST | PHARMACIST | CASHIER | STORE1 | STORE2 |
|---|---|---|---|---|---|---|---|---|---|
| patient.view | L | F | F | F | L | L | L | | |
| patient.create | | F | | | | | | | |
| duplicate.review | F | | | | | | | | |
| appointment.manage | | F | | | | | | | |
| consultation.view | | | F | L | L | | | | |
| diagnosis.edit | | | | | | | | | |
| prescription.enter | | | | | | F | | | |
| prescription.verify | | | | | | F | | | |
| admission.create | | | F | | | | | | |
| discharge.authorize | | | F | | | | | | |
| bed.allocate | | L | F | F | | | | | |
| nursing.note | | | F | F | | | | | |
| vitals.record | | | F | F | | | | | |
| mar.administer | | | | F | | | | | |
| therapy.session.record | | | L | | F | | | | |
| pharmacy.dispense | | | | | | F | | | |
| inventory.receive | | | | | | F | | | |
| inventory.adjust | | | | | | F | | | |
| invoice.create | | | | | | | F | | |
| invoice.finalize | | | | | | | F | | |
| invoice.discount | F | | | | | | L | | |
| payment.receive | | | | | | | F | | |
| refund.request | | | | | | | F | | |
| refund.approve | F | | | | | | | | |
| report.financial | F | | | | | L | L | | |
| user.manage | F | | | | | | | | |
| role.manage | F | | | | | | | | |
| audit.view | F | | | | | | | | |
| transfer.request | | | | | | F | | | |
| transfer.issue | | | | | | L | | F | F |
| transfer.receive | | | | | | L | | F | F |
| store1.view / receive / issue / count | L | | | | | | | F | |
| store2.view / receive / issue / count | L | | | | | | | | F |
| qc.approve | | | | | | | | | F |
| recipe.manage | L | | | | | | | | F |
| production.record | L | | | | | | | | F |
| dayprint.print | F | F | | F | | F | F | F | F |
| sync.status.view | F | | | | | L | L | L | L |
| conflict.resolve | F | | | | | L | L | L | L |
| user.scope.assign | F | | | | | | | | |
| settings.edit | F | | | | | | | | |

## Data scope (from [PLAN] "Data scope")

| Role | Can see | Cannot see |
|---|---|---|
| Admin | Everything; store data read-only unless also given a store role | Nothing is hidden, and every view is logged |
| Reception | Demographics, appointments, visits, bed availability | Clinical notes, prescriptions, stock |
| Doctor | Full patient history: visits, prescriptions as typed, dispensing, admissions, allergies | Stock and store data, payments |
| Nurse | Admitted patients in their own ward: orders, MAR, vitals, rounds | Other wards (unless the patient is transferred), stock values |
| Therapist | Own assigned sessions and those patients' therapy records | Other clinical notes, money |
| Pharmacist | Prescriptions, allergies, counter stock, own transfer requests | Store 1 and Store 2 stock (pending decision), consultation notes |
| Head Office store keeper | Store 1 items, batches, ledger, counts, transfers in and out of Store 1 | Store 2, patients, prescriptions, money |
| Manufacturing store keeper | Store 2 raw materials, lots, quality checks, recipes, production, finished lots, its transfers | Store 1, patients, prescriptions, money |
| Cashier | Charges, invoices, payments, advances | Clinical notes, stock |

Q15 ("May the pharmacist see store stock?") is answered "Set by permissions: admin decides per role", so the pharmacist default stays as above and admin can change it.

## Steps

1. Failing ITs first (`backend/src/test/java/com/zettab/ahms/identity/IdentitySchemaIT.java`, extends `PostgresIntegrationTest`) → verify: they fail before the migrations exist.
2. `V003__core_identity.sql`: `core.app_user` (id, username unique, display_name, status ACTIVE/LOCKED/DISABLED, mfa_enabled, last_sign_in_at, created_at), `core.role` (id, code unique, name, description, created_at), `core.permission` (id, key unique with a format check, description, area), `core.role_permission` (role, permission, limited; PK both), `core.user_role` (user, role; PK both), `core.user_store_scope` (user, location_code, level NONE/VIEW/FULL; PK user+location) → verify: schema ITs pass.
3. `R__core_permission_catalogue.sql` (47 keys, upsert, no deletes) → verify: catalogue IT compares the exact key set.
4. `R__core_role_defaults.sql` (nine roles + matrix above, insert-only for new roles) → verify: role IT checks every cell of the matrix; re-running the script after removing a grant does not put it back.
5. `docs/security/rbac-permissions.md` (every key: description, area, default roles with F/L, scope rule; the "not in the R1 catalogue" list) and `docs/security/data-scope.md` → verify: an IT reads the doc and checks every seeded key is listed.
6. CHANGELOG, affected docs → verify: `./mvnw -B verify` green, 0 integration tests skipped.

## What changed from the plan

- Review round 1: the matrix row `diagnosis.edit` no longer gives DOCTOR a grant. Hospital Q17 is Answered ("the doctor only views; the pharmacist enters") and outranks the [PLAN] matrix. The key stays in the catalogue; admin grants it per role.
