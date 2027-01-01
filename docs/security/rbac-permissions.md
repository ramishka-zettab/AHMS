# Permissions and default roles

Source: the system plan, "Permissions" matrix (AHMS-118, [plan](../superpowers/plans/2026-12-19-ahms-118-identity-schema-permissions.md)). The keys and defaults are seeded by two repeatable Flyway scripts:
`backend/src/main/resources/db/migration/R__core_permission_catalogue.sql` and `R__core_role_defaults.sql`. Tables are in `V003__core_identity.sql`.

- **Default roles** (code, name): ADMIN Admin, RECEPTION Receptionist, DOCTOR Doctor, NURSE Nurse, THERAPIST Therapist, PHARMACIST Pharmacist, CASHIER Cashier, STORE1_KEEPER Head Office store keeper, STORE2_KEEPER Manufacturing store keeper.
- **F** = full grant (`limited = false`). **L** = limited grant (`limited = true`). Not listed = no grant. A user can hold several roles, and their grants add up.
- **Scope rule:** a limited grant is narrowed by the role's row in [data-scope.md](data-scope.md). A limited grant passes the permission check (`AhmsPermissionEvaluator`) and is then narrowed in code by `DataScope` and `ScopeSql` (see [data-scope.md](data-scope.md#how-it-is-enforced)). A full grant has no extra narrowing beyond the role's data scope. The role builder lets a limited grant be chosen only for keys that the code narrows (`LimitedGrants`); for any other key it acts as a full one in some or all places (`inventory.receive` and `settings.edit` are refused in some places only) (AHMS-291). A role keeps a limited grant it already has, including the default ones that nothing narrows yet. Across roles, a full grant beats a limited one for the same key.
- **A new key for a role that already exists** is granted by a versioned migration, because the role script grants only to roles it creates (`V016` grants `settings.clinical.approve` to an existing DOCTOR role, AHMS-144; `V043` grants `queue.serve` to it, AHMS-139; `V055` grants `stock.count.approve` to ADMIN, AHMS-109; `V065` grants the `package.*` keys, AHMS-53; `V066` grants `treatment.plan.manage`, AHMS-61).
- **Admin can change grants** (and add roles) afterwards. The defaults are inserted only once: a role is created, with its default grants, only if its code is missing. Re-running the script never puts back a grant that admin removed. A default role that admin deleted is created again, with its default grants, the next time this script's file is edited (a role added to the file later must still get its defaults); to retire a role, disable its users or remove its grants instead of deleting it. The key catalogue itself is refreshed on every change to its script (new keys, description, area) and keys are never deleted.
- **One's own account needs no key.** Changing your own password (AHMS-258) is open to every signed-in user through `@SignedInEndpoint`, so no role can lose it. It is never used for hospital data or another person's account.
- The [V10] prototype's role builder keys and permission grid need no new keys; both are mapped in [[V10] role builder](#v10-role-builder).

## Keys

Roles: ADM Admin, REC Receptionist, DOC Doctor, NUR Nurse, THE Therapist, PHA Pharmacist, CSH Cashier, ST1 Head Office store keeper, ST2 Manufacturing store keeper.

| Key | Description | Area | Default roles |
|---|---|---|---|
| `patient.view` | See a patient's record | patient | ADM L, REC F, DOC F, NUR F, THE L, PHA L, CSH L |
| `patient.create` | Register a new patient and edit demographics | patient | REC F |
| `patient.document.view` | List and download a patient's documents | patient | REC F, DOC F |
| `patient.document.upload` | Add a document to a patient's record | patient | REC F, DOC F |
| `duplicate.review` | Review and merge possible duplicate patient records | patient | ADM F |
| `appointment.manage` | Book, change and cancel appointments and manage the queue | patient | REC F |
| `queue.serve` | Call the next patient in one's own queue. The queue screen also needs a full `patient.view` grant (AHMS-139, added after the plan) | patient | DOC F |
| `consultation.view` | View consultation notes | clinical | DOC F, NUR L, THE L |
| `diagnosis.edit` | Record and change a diagnosis | clinical | none (hospital Q17: the doctor only views in OPD; admin grants it per role) |
| `vitals.record` | Record vital signs | clinical | DOC F, NUR F |
| `therapy.session.record` | Record a therapy session | clinical | DOC L, THE F |
| `treatment.plan.manage` | Enter treatment plans and book therapy sessions (AHMS-61, decided by the project owner; no plan matrix row) | clinical | DOC F, THE F |
| `admission.create` | Admit a patient to a ward | inpatient | DOC F |
| `discharge.authorize` | Authorise a patient's discharge | inpatient | DOC F |
| `bed.allocate` | Allocate a patient to a bed or move them to another bed | inpatient | REC L, DOC F, NUR F |
| `nursing.note` | Write nursing notes and rounds | inpatient | DOC F, NUR F |
| `mar.administer` | Record a medicine given on the medication administration record | inpatient | NUR F |
| `prescription.enter` | Enter a prescription exactly as the doctor wrote it | pharmacy | PHA F |
| `prescription.verify` | Check an entered prescription before it is dispensed | pharmacy | PHA F |
| `pharmacy.dispense` | Dispense medicine at the pharmacy counter | pharmacy | PHA F |
| `inventory.view` | View pharmacy counter stock, batches and stock alerts. Only a full grant opens the screens (AHMS-133, added after the plan) | pharmacy | PHA F |
| `catalogue.manage` | Maintain the medicine catalogue and its units, and import it (AHMS-80, added after the plan) | pharmacy | PHA F |
| `inventory.receive` | Receive stock into the pharmacy counter store | pharmacy | PHA F |
| `inventory.adjust` | Adjust pharmacy counter stock after a count or loss | pharmacy | PHA F |
| `transfer.request` | Request a stock transfer to the pharmacy counter | stores | PHA F |
| `transfer.issue` | Issue stock on a transfer | stores | PHA L, ST1 F, ST2 F |
| `transfer.receive` | Receive stock on a transfer | stores | PHA L, ST1 F, ST2 F |
| `store1.view` | View Head Office store items, batches and ledger | stores | ADM L, ST1 F |
| `store1.receive` | Receive stock into the Head Office store | stores | ADM L, ST1 F |
| `store1.issue` | Issue stock from the Head Office store | stores | ADM L, ST1 F |
| `store1.count` | Count stock in the Head Office store | stores | ADM L, ST1 F |
| `store2.view` | View Manufacturing store materials, lots and ledger | stores | ADM L, ST2 F |
| `store2.receive` | Receive materials into the Manufacturing store | stores | ADM L, ST2 F |
| `store2.issue` | Issue materials from the Manufacturing store | stores | ADM L, ST2 F |
| `store2.count` | Count stock in the Manufacturing store | stores | ADM L, ST2 F |
| `stock.count.approve` | Approve or reject a stock count whose difference is above tolerance (AHMS-109, Q25; no plan matrix row) | stores | ADM F |
| `qc.approve` | Approve or reject a quality check | stores | ST2 F |
| `recipe.manage` | Create and change production recipes | stores | ADM L, ST2 F |
| `production.record` | Record a production run | stores | ADM L, ST2 F |
| `package.sell` | Sell a treatment package and see what is left of it. A limited grant sees the list and sells nothing (AHMS-53, decided by the project owner; no plan matrix row) | billing | ADM L, REC F, CSH F |
| `package.cancel` | Cancel an unused treatment package and reverse its charge (AHMS-53, proposed: Admin, like `refund.approve`) | billing | ADM F |
| `invoice.create` | Create an invoice | billing | CSH F |
| `invoice.finalize` | Finalise an invoice | billing | CSH F |
| `invoice.discount` | Apply a discount to an invoice | billing | ADM F, CSH L |
| `payment.receive` | Receive a payment or an advance | billing | CSH F |
| `refund.request` | Request a refund | billing | CSH F |
| `refund.approve` | Approve a refund | billing | ADM F |
| `report.financial` | View financial reports | reports | ADM F, PHA L, CSH L |
| `report.view` | Open the reports area; each report also needs its own permission | reports | ADM F, PHA F, CSH F, ST1 F, ST2 F |
| `dayprint.print` | Print the end-of-day sheet | reports | ADM F, REC F, NUR F, PHA F, CSH F, ST1 F, ST2 F |
| `user.manage` | Create, edit, lock and disable users | admin | ADM F |
| `role.manage` | Create roles and change which permissions a role has | admin | ADM F |
| `user.scope.assign` | Assign roles and store scope to users | admin | ADM F |
| `audit.view` | Search and export the audit log | admin | ADM F |
| `settings.edit` | Change system settings (no matrix row: Admin only, from the plan's Admin role card) | admin | ADM F |
| `settings.clinical.approve` | Approve clinical settings before they are used. Whoever proposed a value cannot approve it (AHMS-144, no plan matrix row) | admin | DOC F |
| `sync.status.view` | See what is waiting to sync from this computer | sync | ADM F, PHA L, CSH L, ST1 L, ST2 L |
| `conflict.resolve` | Resolve a sync conflict | sync | ADM F, PHA L, CSH L, ST1 L, ST2 L |

Scope notes for limited grants, from the plan: Admin on `store1.*`, `store2.*`, `recipe.manage` and `production.record` is read-only unless Admin also holds the store role. Nurse sees only admitted patients in their own ward. Therapist sees only their own assigned sessions. The plan does not define the other limited grants beyond the role's data scope. Full rules per role: [data-scope.md](data-scope.md).

## Acting on other accounts (AHMS-289)

Without `role.manage`, a user can create a password reset link for, disable, enable or change the roles or store access of an account only if they hold every permission that account has (a limited grant does not cover a full one) and at least its level at every store. They also cannot raise their own store level with their own account. This does not stop them inviting a second account and using it to raise their level. Holders of `role.manage` are not restricted, as they can already give themselves any role; of the default roles only Admin has `user.manage`, and Admin has `role.manage`.

Inviting a new user is not covered: `user.scope.assign` already allows giving those roles.

## [V10] role builder

Read on 2026-12-30 from the [V10] prototype, screen "Roles and permissions" (AHMS-235). The screen has two parts: a form where admin creates a role (14 permission keys, plus Store 1 and Store 2 access), and a grid of default access by area. Every entry in both is mapped to existing keys, so AHMS-235 added no key and changed no grant. Where [V10] and the system plan differ, the plan defaults above stand.

### Role builder keys

| [V10] key | [V10] label | Catalogue keys |
|---|---|---|
| `patient.view` | View patients | `patient.view` |
| `patient.register` | Register patients | `patient.create` |
| `history.view` | View patient history | `consultation.view`, `patient.view` (both as full grants: what the [history API](../api/patient-history.md) needs) |
| `rx.enter` | Type paper prescriptions | `prescription.enter` |
| `rx.check` | Check prescriptions against the paper | `prescription.verify` |
| `dispense` | Dispense | `pharmacy.dispense` |
| `store.view` | View store stock | `store1.view`, `store2.view`, for the stores chosen |
| `store.receive` | Receive into a store | `store1.receive`, `store2.receive`, for the stores chosen |
| `store.issue` | Issue from a store | `store1.issue`, `store2.issue`, for the stores chosen |
| `production.record` | Record production | `production.record` |
| `invoice` | Invoices and payments | `invoice.create`, `invoice.finalize`, `payment.receive` |
| `refund.approve` | Approve refunds | `refund.approve` |
| `settings.edit` | Edit settings (prices, rules, taxes, limits) | `settings.edit` |
| `dayprint` | End-of-day print | `dayprint.print` |

Store 1 and Store 2 access is None, View or Full for each created role. It says which of the `store1.*` and `store2.*` keys the `store.*` entries stand for. The builder has no entry for stock counts (`store1.count`, `store2.count`, `stock.count.approve`), for the pharmacy counter stock (`inventory.*`) for patient documents (`patient.document.*`), for treatment packages (`package.*`) or for treatment plans (`treatment.plan.manage`).

### Default access grid

A grid of 16 areas by 10 roles, each cell Full, Limited ("own patients or read-only") or None.

Role codes as in the key table, plus GOV Clinical governance (not seeded: Release 2, AHMS-114). The "Grid" column lists the cells that are not None.

| [V10] area | Grid | Keys |
|---|---|---|
| Patient registration | REC F, DOC L, NUR L, THE L, CSH L, ADM L | `patient.view`, `patient.create`, `duplicate.review` |
| Appointments and queue | REC F, DOC L, THE L, CSH L, ADM L | `appointment.manage` |
| Consultation and prescribing | DOC L, PHA F, GOV L | `consultation.view`, `diagnosis.edit`, `prescription.enter`, `prescription.verify` |
| Ward, rounds and MAR | DOC F, NUR F, PHA L, GOV L | `admission.create`, `discharge.authorize`, `bed.allocate`, `nursing.note`, `mar.administer`, `vitals.record` |
| Therapy and Panchakarma | REC L, DOC F, NUR L, THE F, GOV L | `therapy.session.record`, `treatment.plan.manage` |
| Pharmacy and stock | DOC L, NUR L, PHA F, ADM L | `pharmacy.dispense`, `inventory.view`, `inventory.receive`, `inventory.adjust`, `catalogue.manage` |
| Store 1 · Head Office products | ADM L, ST1 F | `store1.view`, `store1.receive`, `store1.issue`, `store1.count` |
| Store 2 · raw materials and production | ADM L, ST2 F | `store2.view`, `store2.receive`, `store2.issue`, `store2.count`, `qc.approve`, `recipe.manage`, `production.record` |
| Store transfers | PHA L, ADM L, ST1 F, ST2 F | `transfer.request`, `transfer.issue`, `transfer.receive` |
| Billing and payments | REC L, PHA L, CSH F, ADM L | `invoice.create`, `invoice.finalize`, `payment.receive`, `refund.request` |
| Discount and refund approval | ADM F | `invoice.discount`, `refund.approve` |
| Reports | DOC L, PHA L, CSH L, ADM F, GOV L, ST1 L, ST2 L | `report.view`, `report.financial` |
| End-of-day print | REC L, NUR L, PHA L, CSH L, ADM F, ST1 L, ST2 L | `dayprint.print` |
| Users and settings | ADM F | `user.manage`, `role.manage`, `user.scope.assign`, `settings.edit` |
| Audit log | ADM F, GOV L | `audit.view` |
| Clinical templates | DOC L, THE L, PHA L, GOV F | `settings.clinical.approve` |

`sync.status.view`, `conflict.resolve`, `patient.document.view` and `patient.document.upload` have no area in the grid.

- **Clinical templates** covers writing and signing off templates and consent wording. Only the sign-off has a key (`settings.clinical.approve`). No template editor exists yet; the feature that adds one adds its key.

**Differences from the seeded defaults**, by area (GOV left out). A role is listed when the grid and the defaults disagree about whether it has any access to the area:

| [V10] area | In the grid, no default key | Default key, None in the grid |
|---|---|---|
| Patient registration | - | PHA |
| Appointments and queue | DOC, THE, CSH, ADM | - |
| Consultation and prescribing | - | NUR, THE |
| Ward, rounds and MAR | PHA | REC |
| Therapy and Panchakarma | REC, NUR | - |
| Pharmacy and stock | DOC, NUR, ADM | - |
| Store transfers | ADM | - |
| Billing and payments | REC, PHA, ADM | - |
| Discount and refund approval | - | CSH |
| Reports | DOC | - |
| Clinical templates | THE, PHA | - |

## Plan matrix names not in the R1 catalogue

These names appear in the plan matrix but not in the Jira key list, so they are not seeded. Where the matrix combines them on one row with a seeded key, the default roles of that row are given to the seeded key.

| Plan name | What happens |
|---|---|
| `patient.update` | Folded into `patient.create` (plan row "patient.create / update") |
| `bed.transfer` | Folded into `bed.allocate` (plan row "bed.allocate / transfer") |
| `queue` | Folded into `appointment.manage` (plan row "appointment.manage, queue"). A doctor advances only their own queue with `queue.serve` |
| `consultation.create`, `consultation.finalize`, `consultation.amend` | Not seeded. The plan says "if the hospital keeps it", and hospital question Q17 says the doctor only views |
| `assessment.record` | Not seeded |
