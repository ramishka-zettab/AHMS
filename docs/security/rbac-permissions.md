# Permissions and default roles

Source: the system plan, "Permissions" matrix (AHMS-118, [plan](../superpowers/plans/2026-12-19-ahms-118-identity-schema-permissions.md)). The keys and defaults are seeded by two repeatable Flyway scripts:
`backend/src/main/resources/db/migration/R__core_permission_catalogue.sql` and `R__core_role_defaults.sql`. Tables are in `V003__core_identity.sql`.

- **Default roles** (code, name): ADMIN Admin, RECEPTION Receptionist, DOCTOR Doctor, NURSE Nurse, THERAPIST Therapist, PHARMACIST Pharmacist, CASHIER Cashier, STORE1_KEEPER Head Office store keeper, STORE2_KEEPER Manufacturing store keeper.
- **F** = full grant (`limited = false`). **L** = limited grant (`limited = true`). Not listed = no grant. A user can hold several roles, and their grants add up.
- **Scope rule:** a limited grant is narrowed by the role's row in [data-scope.md](data-scope.md). A limited grant passes the permission check (`AhmsPermissionEvaluator`) and is then narrowed in code by `DataScope` and `ScopeSql` (see [data-scope.md](data-scope.md#how-it-is-enforced)). A full grant has no extra narrowing beyond the role's data scope. Across roles, a full grant beats a limited one for the same key.
- **A new key for a role that already exists** is granted by a versioned migration, because the role script grants only to roles it creates (`V016` grants `settings.clinical.approve` to an existing DOCTOR role, AHMS-144).
- **Admin can change grants** (and add roles) afterwards. The defaults are inserted only once: a role is created, with its default grants, only if its code is missing. Re-running the script never puts back a grant that admin removed. A default role that admin deleted is created again, with its default grants, the next time this script's file is edited (a role added to the file later must still get its defaults); to retire a role, disable its users or remove its grants instead of deleting it. The key catalogue itself is refreshed on every change to its script (new keys, description, area) and keys are never deleted.
- Keys from the [V10] prototype's role builder are not in this catalogue yet. They are follow-up AHMS-235.

## Keys

Roles: ADM Admin, REC Receptionist, DOC Doctor, NUR Nurse, THE Therapist, PHA Pharmacist, CSH Cashier, ST1 Head Office store keeper, ST2 Manufacturing store keeper.

| Key | Description | Area | Default roles |
|---|---|---|---|
| `patient.view` | See a patient's record | patient | ADM L, REC F, DOC F, NUR F, THE L, PHA L, CSH L |
| `patient.create` | Register a new patient and edit demographics | patient | REC F |
| `duplicate.review` | Review and merge possible duplicate patient records | patient | ADM F |
| `appointment.manage` | Book, change and cancel appointments and manage the queue | patient | REC F |
| `consultation.view` | View consultation notes | clinical | DOC F, NUR L, THE L |
| `diagnosis.edit` | Record and change a diagnosis | clinical | none (hospital Q17: the doctor only views in OPD; admin grants it per role) |
| `vitals.record` | Record vital signs | clinical | DOC F, NUR F |
| `therapy.session.record` | Record a therapy session | clinical | DOC L, THE F |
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
| `qc.approve` | Approve or reject a quality check | stores | ST2 F |
| `recipe.manage` | Create and change production recipes | stores | ADM L, ST2 F |
| `production.record` | Record a production run | stores | ADM L, ST2 F |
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

## Plan matrix names not in the R1 catalogue

These names appear in the plan matrix but not in the Jira key list, so they are not seeded. Where the matrix combines them on one row with a seeded key, the default roles of that row are given to the seeded key.

| Plan name | What happens |
|---|---|
| `patient.update` | Folded into `patient.create` (plan row "patient.create / update") |
| `bed.transfer` | Folded into `bed.allocate` (plan row "bed.allocate / transfer") |
| `queue` | Folded into `appointment.manage` (plan row "appointment.manage, queue") |
| `consultation.create`, `consultation.finalize`, `consultation.amend` | Not seeded. The plan says "if the hospital keeps it", and hospital question Q17 says the doctor only views |
| `assessment.record` | Not seeded |
