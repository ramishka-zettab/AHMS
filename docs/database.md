# Database

- **Jira:** AHMS-47 (M00 · Foundation, Sprint 0)
- **Database:** PostgreSQL 18, one database, 13 schemas, migrated by Flyway only (stack: [ADR-0001](decisions/ADR-0001-stack.md))
- **Status:** first draft. Each module's schema task refines its own part of this document in the same PR as its migration.

Sources: the AHMS system plan (Technology, "Database conventions", "Schemas, entities and API groups", Rules, Money,
Offline), the hospital questions register ([Q8](hospital/hospital-questions.md)), and the migrations already on `dev`
(`V001` to `V013` and the three `R__` scripts). Where the plan is silent, this document records what those migrations
already do. "Built" below means "in a migration on `dev`"; everything else is planned.

## 1. Conventions

### Schemas and ownership
- One schema per module owner, created in `V001__baseline_schemas.sql`: `core`, `patient`, `opd`, `clinical`,
  `ayurveda`, `treatment`, `ipd`, `pharmacy`, `stores`, `mfg`, `billing`, `sync`, `audit`. Reporting has no schema; it
  reads.
- Each module owns its tables, repositories, services and endpoints and never reads another module's repository
  (plan, Architecture). The same holds in SQL: a module's migration creates and changes only its own schema's objects.
- A foreign key to another schema is allowed only when the referenced table already exists in an earlier migration
  (for example `core.app_user`). Otherwise the column is a plain code column with a comment, as
  `core.user_store_scope.location_code` is (it holds a `pharmacy.stock_location` code; no foreign key yet), and `core.user_ward.ward_code` (it holds an `ipd.ward` code; no foreign key yet).

### Names
- `snake_case`, singular table names (`app_user`, `audit_event`). Reserved words are avoided (`user` is `app_user`;
  the audit column is `user_id`).
- Constraints and indexes are named: a `CHECK` is `<table>_<what>` (`app_user_status`, `permission_key_format`),
  a unique index `<table>_<column>_key` (`app_user_username_lower_key`), another index `<table>_<column>_idx`. A plain
  inline `UNIQUE` keeps PostgreSQL's default name, which has the same `<table>_<column>_key` form (`role_code_key`).

### Foreign keys and constraints
- Every relationship between tables of the same schema is a declared foreign key. Columns are `NOT NULL` unless a
  missing value has a meaning (for example `audit_event.device_id`).
- Join tables (`user_role`, `role_permission`, `user_store_scope`, `role_store_scope`, `user_ward`) use `ON DELETE CASCADE` toward the rows they
  join, so removing a role or user removes its grants. Other tables keep the default (no cascade), so history cannot
  vanish by deleting a parent. (The default for new tables is proposed; V003 only has the join-table case.)
- A foreign key column that is not the first column of a key gets an index (`user_role_role_id_idx`,
  `role_permission_permission_id_idx`).
- Rules the database can enforce are `CHECK`, `UNIQUE` or exclusion constraints, with a test that proves them (see
  [section 3](#3-database-level-integrity-rules)).

### Keys and readable numbers
- **Built:** every table has `id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY` (join tables use a composite key).
- **Plan says UUID keys.** This is open, see [section 5](#5-open-points). Until decided, new tables follow what is built.
- Human-readable numbers (patient number, invoice, receipt, temporary offline number) are separate columns, never
  the key. Each is `NOT NULL UNIQUE`, issued by the number sequence service (AHMS-149) inside the transaction that
  creates the record, and never reused, edited or deleted ("numbers are permanent once issued").
- Formats are the standard default for Q8, approved by the project owner to build on (2026-12-19), not yet approved by
  the hospital. Change them in settings, not in code (see [Settings](#settings-not-code)).

| Number | Default format | Restarts |
|---|---|---|
| Patient | `PID` + 6 digits (`PID000001`) | never |
| Offline patient (temporary) | `TMP-<device short name>-<4 digits>` (`TMP-REC1-0001`), replaced on upload | per device |
| Invoice | `INV-<year>-<6 digits>` | each year |
| Receipt | `RCP-<year>-<6 digits>` | each year |

Open: the plan's hero map still shows `PAT-2027-00001` and offline receipts with a device prefix (conflict C4, AHMS-217).

### Money, quantities and time
- Money is `numeric` in LKR with an explicit precision and scale, never `float`, `real` or `double precision`. The
  exact scale is set once in the charge contract (AHMS-154): `numeric(14,2)` for amounts and prices, `numeric(12,3)`
  for quantities (`billing.charge`, `V005`), matching `shared.money.Money`.
- Stock quantities are kept in the **base unit** (smallest unit), so a part-used bag or bottle stays exact. Each
  medicine has a purchase unit, a base unit and a dispensing unit, with validated conversions (AHMS-72).
- Timestamps are `timestamptz` and stored in UTC. The JDBC time zone is UTC. They are shown in Asia/Colombo.
- Clinical entries carry `event_at` (when it happened) beside `entered_at` (when it was typed), so late entries are
  labelled.
- Where a table records when a row was created, the column is `created_at timestamptz NOT NULL DEFAULT now()`
  (`app_user`, `role`). Join tables and `permission` have none, and `audit_event` uses `at`. Who changed what is in the
  audit log, not in per-table columns.

### Text
- Names, addresses and clinical free text are stored as typed in Unicode (UTF-8), never machine-translated.
- Display names of lists that the hospital edits carry English, Sinhala and Tamil values, because the plan requires
  all three languages in the interface. Built in `core.ref_item` (AHMS-152): `label_en` is required, `label_si` and
  `label_ta` are nullable until the hospital supplies them, and readers fall back to English. See [reference-data.md](reference-data.md).

### Status columns and lookup lists
- A fixed status is `varchar` with a named `CHECK` (`app_user.status` is `ACTIVE`, `LOCKED` or `DISABLED`), not a
  PostgreSQL `enum` type, so adding a value is a normal migration.
- A value that an admin may change (categories, room types, reasons) is a row in a reference-data table, read at
  runtime, never a `CHECK` list and never a Java constant.

### Settings, not code
- Prices, taxes, discount and approval limits, package rules, round times, retention periods and every threshold are
  admin settings (AHMS-144) or price-list rows (AHMS-86). Prototype values are invented and never copied into a
  migration or seed script.

### Never overwrite, never delete
- Finalised invoices and payments are never edited. Corrections are refunds, reversals and credit notes.
- A finalised clinical note is locked. Changing it adds a new version with `version` and `amends_id`, keeping the old
  one. A wrong entry is voided with a reason, never deleted.
- `audit.audit_event` is append-only and hash-chained ([audit.md](modules/audit.md)).
- Ordinary tables use a status or void marker where history matters; a hard `DELETE` is for rows with no history
  value (for example a removed `role_permission` grant).

### Concurrency and transactions
- Editable entities use optimistic locking (the plan says only "optimistic locking"). Proposed: a
  `lock_version bigint NOT NULL DEFAULT 0` column mapped with JPA `@Version`, named apart from the clinical `version`
  (amendments). `patient.patient` is the first table with it (V010, AHMS-46), so the name is confirmed.
- Stock and money changes run in one transaction with the record they belong to (dispensing and its stock movement
  and charge; a payment and its allocations). Retries are made safe by an idempotency key (charges, sync changes).
- Hibernate only checks the schema (`ddl-auto=validate`); Flyway owns it.

## 2. ER diagrams (first draft)

Entity names are the ones in the plan's schema table. **Built** tables show their real columns. Other entities show
names and relationships only: the plan gives no columns, so none are invented here. A relationship line is either
stated in the plan or needed by a child table (an item belongs to its parent); each module task checks its own.
`_ITEM` in the plan's treatment row is read as `TREATMENT_PLAN_ITEM` (built as `treatment_plan_line`), and the plan's lowercase "settings" is read as `SETTING`.

### Overview across schemas
```mermaid
erDiagram
    APP_USER ||--o{ AUDIT_EVENT : "refers to, no FK"
    PATIENT ||--o{ APPOINTMENT : books
    PATIENT ||--o{ VISIT : attends
    APPOINTMENT |o--o| VISIT : "becomes"
    VISIT ||--o{ CONSULTATION : has
    VISIT ||--o{ PRESCRIPTION : "is for"
    PATIENT ||--o{ ADMISSION : has
    PATIENT ||--o{ TREATMENT_PLAN : has
    PRESCRIPTION ||--o{ DISPENSING : "is dispensed as"
    DISPENSING ||--|{ DISPENSING_LINE : has
    LOT ||--o{ DISPENSING_LINE : "supplies"
    PATIENT ||--o{ CHARGE : "is billed"
    CHARGE |o--o| INVOICE_ITEM : "is invoiced as"
    INVOICE ||--o{ INVOICE_ITEM : has
    DEVICE ||--o{ SYNC_BATCH : uploads
```

### core (identity, settings, reference data, numbering)
```mermaid
erDiagram
    APP_USER {
        bigint id PK
        varchar username "unique on lower(username)"
        varchar display_name
        varchar status "ACTIVE, LOCKED, DISABLED"
        varchar email "unique on lower(email); null on older accounts"
        boolean mfa_enabled
        varchar disabled_reason "code; only when DISABLED"
        timestamptz last_sign_in_at
        timestamptz created_at
    }
    ROLE {
        bigint id PK
        varchar code UK
        varchar name
        text description
        text can_see "data scope shown to the admin"
        text cannot_see
        bigint lock_version
        timestamptz created_at
    }
    USER_ROLE_CHANGE {
        bigint id PK
        bigint user_id FK
        varchar reason "append-only"
        varchar changed_by
        timestamptz changed_at
    }
    ROLE_STORE_SCOPE {
        bigint role_id PK, FK
        varchar location_code PK "stock_location code, no FK"
        varchar level "VIEW, FULL"
    }
    PERMISSION {
        bigint id PK
        varchar key UK "dotted lowercase, e.g. patient.view"
        text description
        varchar area
    }
    ROLE_PERMISSION {
        bigint role_id PK, FK
        bigint permission_id PK, FK
        boolean limited
    }
    USER_ROLE {
        bigint user_id PK, FK
        bigint role_id PK, FK
    }
    USER_STORE_SCOPE {
        bigint user_id PK, FK
        varchar location_code PK "stock_location code, no FK"
        varchar level "NONE, VIEW, FULL"
    }
    SETTING {
        bigint id PK
        varchar setting_key UK "e.g. money.tax_rate"
        varchar group_code
        varchar value_type
        varchar value "in force; null = unset"
        boolean requires_clinical_approval
        varchar pending_value
        bigint pending_by FK
        bigint updated_by FK
        bigint lock_version
    }
    SETTING_HISTORY {
        bigint id PK
        bigint setting_id FK
        varchar action "CHANGED, PROPOSED, APPROVED, REJECTED"
        varchar old_value
        varchar new_value
        bigint changed_by FK
        timestamptz changed_at
    }
    SETTING ||--o{ SETTING_HISTORY : "changed by"
    APP_USER ||--o{ SETTING_HISTORY : makes
    APP_USER ||--o{ USER_ROLE_CHANGE : "why roles changed"
    APP_USER ||--o{ USER_ROLE : holds
    ROLE ||--o{ USER_ROLE : "granted to"
    ROLE ||--o{ ROLE_PERMISSION : grants
    PERMISSION ||--o{ ROLE_PERMISSION : "granted by"
    APP_USER ||--o{ USER_STORE_SCOPE : "may use"
    ROLE ||--o{ ROLE_STORE_SCOPE : "may give"
    USER_CREDENTIAL {
        bigint user_id PK "FK"
        varchar password_hash "Argon2id"
        timestamptz password_changed_at
        integer failed_attempts "wrong passwords in a row"
    }
    AUTH_SESSION {
        uuid id PK
        bigint user_id FK
        char refresh_hash UK "SHA-256"
        timestamptz last_seen_at
        timestamptz ended_at
        varchar end_reason "LOGOUT, TOKEN_REUSE, PASSWORD_RESET, USER_DISABLED, PASSWORD_CHANGED"
        varchar lock_state "LOCKED, DISPLAY"
    }
    AUTH_USED_REFRESH_TOKEN {
        char token_hash PK "SHA-256"
        uuid session_id FK
    }
    PASSWORD_RESET {
        bigint id PK
        bigint user_id FK "one open link per user"
        char token_hash UK "SHA-256"
        timestamptz expires_at
        timestamptz used_at
        timestamptz cancelled_at
    }
    APP_USER ||--o| USER_CREDENTIAL : "signs in with"
    APP_USER ||--o{ AUTH_SESSION : "signed in as"
    AUTH_SESSION ||--o{ AUTH_USED_REFRESH_TOKEN : "replaced"
    APP_USER ||--o{ PASSWORD_RESET : "may use"
```
Built: all of these. The four sign-in tables are AHMS-123 (`V020`, [auth API](api/auth.md)). `SETTING` and `SETTING_HISTORY` are `core.setting` and `core.setting_history` (AHMS-144, `V016`, [M01 identity](modules/M01-identity.md): typed settings; the seed `R__core_setting.sql` only inserts missing keys). Reference data (`REF_LIST`, `REF_ITEM`, AHMS-152: item codes are permanent, a trigger blocks code change and delete) and the
number sequence table `core.number_sequence` (AHMS-149, `V011`, [number-sequences](number-sequences.md): one row per document type, counters only go up) also live in `core` and are not in the plan's entity list.

### patient
```mermaid
erDiagram
    PATIENT ||--o| PATIENT_CONTACT : has
    PATIENT ||--o{ EMERGENCY_CONTACT : has
    PATIENT ||--o{ ALLERGY : has
    PATIENT ||--o{ CONSENT : gives
    PATIENT ||--o{ PATIENT_DOCUMENT : has
    PATIENT_DOCUMENT |o--o{ CONSENT : evidences
    PATIENT {
        bigint id PK
        varchar pid UK
        varchar title_code
        varchar first_name
        varchar last_name
        varchar sex_code
        date date_of_birth
        boolean dob_estimated
        varchar nic
        varchar preferred_language
        varchar patient_type_default
        varchar allergy_status
        varchar referred_by_code
        boolean quick_registered
        varchar status
        bigint lock_version
        timestamptz created_at
    }
    PATIENT_CONTACT {
        bigint id PK
        bigint patient_id FK,UK
        varchar mobile
        varchar other_phone
        varchar email
        text address
        varchar city_code
        timestamptz created_at
    }
    EMERGENCY_CONTACT {
        bigint id PK
        bigint patient_id FK
        varchar name
        varchar relationship_code
        varchar phone
        timestamptz created_at
    }
    ALLERGY {
        bigint id PK
        bigint patient_id FK
        varchar substance
        varchar allergy_type_code
        text reaction
        varchar severity_code
        varchar state
        bigint recorded_by FK
        timestamptz recorded_at
    }
    CONSENT {
        bigint id PK
        bigint patient_id FK
        varchar consent_type
        varchar signed_by
        varchar guardian_name
        varchar guardian_relationship_code
        bigint recorded_by FK
        integer notice_version FK
        timestamptz signed_at
        bigint document_id FK
        timestamptz created_at
    }
    PRIVACY_NOTICE {
        integer version PK
        text text_en
        text text_si
        text text_ta
        bigint approved_by FK
        timestamptz approved_at
        timestamptz created_at
    }
    PATIENT_DOCUMENT {
        bigint id PK
        bigint patient_id FK
        varchar storage_key UK
        varchar name
        varchar content_type
        bigint size_bytes
        bigint uploaded_by FK
        timestamptz uploaded_at
    }
    REGISTRATION_RULE {
        varchar rule_key PK
        integer value
        timestamptz updated_at
    }
```
Built (V010, AHMS-46), all six tables:
- The PID is unique (`patient_pid_key`) and permanent: a trigger rejects any change of `pid`.
- Nothing is deleted: a trigger rejects `DELETE` and `TRUNCATE` on every patient table and the rights are revoked. A record stops being used through `patient.status` or `allergy.state`.
- A record cannot be moved to another patient (`patient_id` is fixed once written) and a document's `storage_key` never changes, so an `UPDATE` cannot take a record off a chart. A consent's document must belong to the same patient (composite foreign key).
- **AHMS-63 (V047):** a document's `content_type` is PDF, JPEG or PNG and its `name` is not blank. The file itself is in S3-compatible storage under `storage_key`, not in the database.
- Lookup codes have no foreign key and hold the item code of a reference list: `title_code` (`title`), `sex_code` (`gender`), `referred_by_code` (`referral_source`), `city_code` (`city`), `relationship_code` (`relationship`), `allergy_type_code` (`allergy_type`), `severity_code` (`allergy_severity`). The lists `city`, `allergy_type` and `allergy_severity` are seeded with no items; the hospital supplies them.
- Phone numbers are digits only in the database. The registration API (AHMS-49) checks the digit count against `patient.registration_rule.PHONE_DIGITS`.
- The required fields of decision Q9 are enforced by the registration API (AHMS-49, `PatientRegistrationValidator`), because quick registration may skip some. The database makes only `pid`, first name, sex, date of birth, language, patient type, allergy status and status mandatory.

Built (V045, AHMS-68), privacy notice and consent:
- `patient.privacy_notice` holds each version of the notice in three languages. A trigger rejects changing or removing the wording: a new wording is a new version, added by a migration (no screen yet). `approved_at` is null while it is a draft. Version 1 is a draft.
- `patient.consent` also holds `guardian_relationship_code` (`relationship` list), `recorded_by` and `notice_version`. They are null on rows written before V045. Photo and research consent are rows of their own.

Built (V014, AHMS-49), registration rules:
- `patient.registration_rule (rule_key PK, value > 0)` holds `PHONE_DIGITS` and `ADULT_AGE_YEARS` (below it a guardian signs the privacy notice). Seeded once by `R__patient_registration_rule.sql` (`ON CONFLICT DO NOTHING`), so an admin's change survives. There is no settings screen for it yet; AHMS-144 built the settings module but did not move these rules into it.

Built (V012, AHMS-56), duplicate detection:
- `patient.duplicate_rule (rule_key PK, value)` is no longer read (AHMS-247): the scoring weights, the flag threshold and the name edit limit are the `limits.duplicate_*` rows of `core.setting`, changed on the settings screen. Those rows were first filled from this table, which is kept, so changing it has no effect.
- `patient.duplicate_flag (id, patient_id FK, candidate_patient_id FK, score, reasons text[], status, decision_reason, primary_patient_id FK, decided_by, decided_at, created_at)`: one flag per unordered pair (unique index on `least/greatest`), status `OPEN`, `NOT_DUPLICATE` (reason required) or `CONFIRMED` (primary must be one of the pair). Flags are never deleted (trigger). A flag never changes a patient row.

### opd (appointments and visits)
```mermaid
erDiagram
    PATIENT ||--o{ APPOINTMENT : books
    PATIENT ||--o{ VISIT : attends
    APPOINTMENT |o--o| VISIT : "becomes (walk-ins have none)"
    VISIT |o--o| QUEUE_TOKEN : "waits with"
    DOCTOR_PROFILE ||--o{ QUEUE_TOKEN : "queues"
    DOCTOR_PROFILE ||--o{ SCHEDULE : works
    DOCTOR_PROFILE ||--o{ LEAVE : takes
    DOCTOR_PROFILE ||--o{ APPOINTMENT : receives
    DOCTOR_PROFILE ||--o{ VISIT : sees
```
Built (V017, AHMS-84), all tables above. A visit is paying or non-paying, has a unique number, and a patient has at most one open visit per day (partial unique index). A trigger refuses deleting a visit, changing its number, patient, date or source, and changing a finished visit except `COMPLETED` to `BILLED`. `consultation_amount` is set on completion (0 when nothing is charged). See [M04](modules/M04-opd.md). `V019` (AHMS-89) adds each queue token's doctor, status and times. `V029` (AHMS-100) adds the visit's optional `complaint` (never blank). `V039` (AHMS-96) adds the appointment's optional `visit_type` with `type_change_reason`: both or neither, the reason never blank. `V040` (AHMS-277) adds `opd.leave.cancelled_at`: a cancelled entry is kept and no longer counts.

### clinical
```mermaid
erDiagram
    VISIT ||--o{ CONSULTATION : has
    CONSULTATION ||--o{ DIAGNOSIS : records
    VISIT ||--o{ PRESCRIPTION : "is for"
    PATIENT ||--o{ PRESCRIPTION : "is for"
    PRESCRIPTION ||--o{ PRESCRIPTION_LINE : lists
    PRESCRIPTION ||--o{ PRESCRIPTION_PHOTO : "is shown by"
```
Built (V051 and V062, AHMS-116): `prescription`, `prescription_line` and `prescription_photo` (rows only added); the
others are planned. `V064` (AHMS-121) adds the statuses `PART_DISPENSED`, `DISPENSED` and `SENT_BACK` with the
send-back reason, person and time; what was dispensed is in `pharmacy.dispensing` and `dispensing_line`. Each
prescription line keeps `factor_to_base`, its unit in base units when saved. A prescription is saved already
checked (`checked_at`, `checked_by` not null) with a unique client `entry_key`, RX number and, unless it was entered in
error, paper number. It holds its visit, patient and doctor. Triggers refuse deleting it and any change but an allowed status change
(`CHECKED` to any other status, `PART_DISPENSED` to `DISPENSED`, `SENT_BACK` to `ENTERED_IN_ERROR`); its lines are written in the same transaction and never changed. See
[M06](modules/M06-prescriptions.md).

### ayurveda
```mermaid
erDiagram
    CONSULTATION ||--o{ AYURVEDA_ASSESSMENT : has
```
`AYURVEDA_ASSESSMENT` has detail records; the plan names no separate entities for them yet.

### treatment

**Built** (`V056`, AHMS-48): `therapy`, `therapy_room`, `therapist_profile` (sex required), `package_def`,
`package_entitlement` (a package sold to a patient), `entitlement_usage` (one row per therapy session counted against
it; the sessions of one day use one package session together),
`treatment_plan`, `treatment_plan_line` and `therapy_session`. Nothing is seeded. See [M10](modules/M10-treatment.md).

- No amount is stored: a therapy and a package point at `billing.price_item`. The service checks that a therapy's item is
  of the category `THERAPY`, and that room type and oil are on their reference lists.
- A session has the status `SCHEDULED`, `IN_PROGRESS`, `DONE`, `PARTIAL`, `SKIPPED`, `CANCELLED` or `NO_SHOW`; the last
  four need a reason.
- A use of a package is never changed or deleted. Afterwards its session stays `DONE` or `PARTIAL` for the same patient,
  and the package keeps its patient and at least the sessions already used. Entitlements, plans and sessions are never deleted.
- `V065` (AHMS-53): a package is sold at a visit or an admission, once per `request_key`, and points at its one charge. It
  is used only by a session within its days (Asia/Colombo). Only an unused package is cancelled, with who, when and why;
  a cancelled one is never used or changed again. The visit or admission it is sold at belongs to its patient.
- `V066` (AHMS-61): a change of a plan adds a `treatment_plan_version` with its start date, package and lines. Versions
  and lines are never changed or deleted, a line is added only in the transaction that adds its version, and the package
  belongs to the plan's patient. A plan keeps its patient and its admission, which is one of that patient's.
- `V067` (AHMS-65): a session has a room and, in `session_therapist`, its therapists. Exclusion constraints refuse a second
  session of a room or therapist within its minutes and buffer, and of a patient within its minutes. A session that does
  not happen has an empty `busy` range, so it frees its time. A trigger allows only the state changes of the lifecycle. `ipd.admission.package_id` still has no foreign key.
- `V068` (AHMS-69): `therapy.uses_heat`; `session_record`, one per session, with the blood pressure, who started and ended it
  and when, and `rule_missed` for an offline start; `session_pre_check`, the checks ticked. What is recorded is never changed
  or deleted.
```mermaid
erDiagram
    PRICE_ITEM ||--o{ THERAPY : prices
    PRICE_ITEM ||--o{ PACKAGE_DEF : prices
    APP_USER ||--o| THERAPIST_PROFILE : "is a"
    PATIENT ||--o{ TREATMENT_PLAN : has
    ADMISSION |o--o{ TREATMENT_PLAN : has
    THERAPY_ROOM ||--o{ THERAPY_SESSION : "is given in"
    THERAPY_SESSION ||--o{ SESSION_THERAPIST : "is given by"
    THERAPIST_PROFILE ||--o{ SESSION_THERAPIST : gives
    TREATMENT_PLAN ||--|{ TREATMENT_PLAN_VERSION : "is versioned in"
    TREATMENT_PLAN_VERSION ||--o{ TREATMENT_PLAN_LINE : lists
    PACKAGE_ENTITLEMENT |o--o{ TREATMENT_PLAN_VERSION : "is planned with"
    THERAPY ||--o{ TREATMENT_PLAN_LINE : "is planned as"
    PACKAGE_DEF ||--o{ PACKAGE_ENTITLEMENT : "is sold as"
    PATIENT ||--o{ PACKAGE_ENTITLEMENT : holds
    ADMISSION |o--o{ PACKAGE_ENTITLEMENT : "is sold with"
    VISIT |o--o{ PACKAGE_ENTITLEMENT : "is sold at"
    CHARGE |o--o| PACKAGE_ENTITLEMENT : "is sent for"
    PATIENT ||--o{ THERAPY_SESSION : has
    THERAPY ||--o{ THERAPY_SESSION : "is given in"
    TREATMENT_PLAN_LINE |o--o{ THERAPY_SESSION : "is done in"
    PACKAGE_ENTITLEMENT ||--o{ ENTITLEMENT_USAGE : "is used by"
    THERAPY_SESSION ||--o| ENTITLEMENT_USAGE : "uses"
    THERAPY_SESSION ||--o| SESSION_RECORD : "is recorded in"
    SESSION_RECORD ||--o{ SESSION_PRE_CHECK : "was checked with"
```

### ipd (inpatient)

**Built** (`V048`, AHMS-73): `ward` (kind `PAYING` or `NON_PAYING`, optional sex), `room` (AC or not), `bed` (state
`FREE`, `RESERVED`, `OCCUPIED`, `CLEANING`, `BLOCKED`), `admission` (`ADMITTED` or `DISCHARGED`), `bed_allocation`,
`bed_move` and `leave`. Nothing is seeded.

- An allocation is a `tstzrange`, active while it has no end. Exclusion constraints (`btree_gist`, installed in `ipd`)
  stop two overlapping allocations of one bed or of one admission.
- It starts open-ended and no later than now, only for an open admission, on a bed in use (bed, room and ward active)
  in a ward of the same kind. It can only be closed, no later than now, and by the commit there must be a discharge or a
  `bed_move` to a later allocation. A discharged admission holds no bed; a change of kind needs a move in the same
  transaction.
- Admissions, allocations, moves and leave are never deleted. A leave starts on an open admission and only its return
  is recorded afterwards.
- A paying room has one active bed, and an occupied bed, its room and its ward cannot be deactivated. A ward's code and kind, a room's ward and a bed's room never change.
- A patient has one open admission; an admission has one open leave, which does not release the bed.
- `V069` (AHMS-74, AHMS-79): ward codes and names, room numbers in a ward and bed numbers in a room are unique whatever
  their case. A bed is `OCCUPIED` exactly while it has an active allocation: an allocation sets it, and the end of one
  sets `CLEANING`. A bed that is blocked or being cleaned takes no patient. `bed_state_change` keeps every change made by
  hand, with who, when and the reason (needed to reserve, block and unblock); it is never changed or deleted.
  `bed.state_mark` names the state a bed is in now and is new at every change of it.
- The admission number format is undecided (AHMS-82), and
  `package_id`, `advance_payment_id` and `core.user_ward.ward_code` have no foreign key yet.
```mermaid
erDiagram
    PATIENT ||--o{ ADMISSION : has
    WARD ||--o{ ROOM : has
    ROOM ||--o{ BED : has
    BED ||--o{ BED_STATE_CHANGE : "is changed in"
    ADMISSION ||--o{ BED_ALLOCATION : "sleeps in"
    BED ||--o{ BED_ALLOCATION : "is held by"
    ADMISSION ||--o{ BED_MOVE : has
    BED_ALLOCATION ||--o| BED_MOVE : "is left by"
    ADMISSION ||--o{ LEAVE : "goes on"
    ADMISSION ||--o{ NURSING_NOTE : has
    ADMISSION ||--o{ VITAL_OBSERVATION : has
    ADMISSION ||--o{ MEDICATION_ADMINISTRATION : has
```

### pharmacy

**Built** (`V024`, AHMS-72): the stock engine. One ledger serves the pharmacy counter (`PH`), Store 1 (`S1`) and Store 2
(`S2`); `stores` and `mfg` use it through the stock service (AHMS-75), never the tables. Quantities are in the item's
base unit. `stock_balance` changes only when a ledger row is inserted; the two triggers that write it run as the
schema owner, so the application's database role (AHMS-45) must get no write right on it. `unit_cost` has four decimals because it is the
cost of one base unit (a gram or a millilitre).

`V026` (AHMS-75) adds `stock_cost`, the moving average cost of an item at one location (also the row a posting locks
first), and on each ledger entry the `unit_cost` it was posted at and the `posting_key` and `line_no` that make a retry
safe. The application's role needs SELECT, INSERT and UPDATE on `lot`, `stock_cost` and `stock_ledger` (UPDATE on the
ledger only for the foreign key lock) and only SELECT on `stock_balance`. See [stock service](modules/M05-stock.md).

`V031` (AHMS-268) adds `retired_at`, `retired_by` and `retire_reason` to `lot`. A lot number is unique among the lots
in use, so a retired lot frees its number. A retired lot never changes and takes no ledger entry.

`dispensing` and `dispensing_line` (`V063`, AHMS-121) record what was given against a prescription, one line per lot in
base units. Both are append-only.

`store1_item` (`V053`, AHMS-142) keeps how the Head Office store counts a catalogue medicine: a unit and the number of
them in a carton (above zero). Its reorder level is the `S1` row of `item_reorder_level`. It holds no stock.

`raw_material` (`V030`, AHMS-21) adds a kind and a reorder level (base unit) to an item of the manufacturing store. The
average weight of a bundle or piece is that item's unit conversion.

**Added** (`V032`, AHMS-80): the medicine catalogue. A medicine is an `item` with a `form_code`. `cost_price` and
`sale_price` are LKR per dispensing unit (a reference figure, not the average-cost valuation); `item_reorder_level`
is in base units, one row per item and location (the catalogue writes `PH` only).

`V034` (AHMS-105) adds `transfer.request_key` (a retried request adds nothing), a trigger that keeps finished transfers
unchanged and their places fixed, and the append-only `transfer_variance` (short and damaged quantities per drawn lot).

`V054` (AHMS-109) adds `stock_count.blind`, `finished_by`, `finished_at` and `counted_by` (everyone who entered a
quantity), and `stock_count_line.counted_ledger_id` (the lot's last entry when it was counted). A location has one unfinished count
(`stock_count_one_unfinished`), a finished count never changes or is deleted, and lines change only while it is open.

```mermaid
erDiagram
    STOCK_LOCATION ||--o{ LOT : holds
    ITEM ||--o{ STOCK_COST : "costs on average"
    STOCK_LOCATION ||--o{ STOCK_COST : "costs on average"
    ITEM ||--o{ LOT : "arrives as"
    ITEM ||--o{ ITEM_UNIT_CONVERSION : "is measured by"
    UNIT ||--o{ ITEM_UNIT_CONVERSION : "used in"
    ITEM ||--o| RAW_MATERIAL : "may be"
    LOT ||--|| STOCK_BALANCE : "has on hand"
    LOT ||--o{ STOCK_LEDGER : "moves by"
    STOCK_LEDGER |o--o| STOCK_LEDGER : "is reversed by"
    STOCK_LOCATION ||--o{ TRANSFER : "sends or receives"
    TRANSFER ||--o{ TRANSFER_LINE : lists
    ITEM ||--o{ TRANSFER_LINE : "is asked for"
    TRANSFER_LINE ||--o{ TRANSFER_LINE_LOT : "is drawn from"
    LOT ||--o{ TRANSFER_LINE_LOT : supplies
    TRANSFER_LINE_LOT ||--o| TRANSFER_VARIANCE : "falls short as"
    STOCK_LOCATION ||--o{ STOCK_COUNT : "is counted by"
    STOCK_COUNT ||--o{ STOCK_COUNT_LINE : lists
    LOT ||--o{ STOCK_COUNT_LINE : "is counted as"
    ITEM ||--o{ ITEM_REORDER_LEVEL : "is reordered at"
    STOCK_LOCATION ||--o{ ITEM_REORDER_LEVEL : "keeps"
    ITEM ||--o| STORE1_ITEM : "Head Office list"
    PRESCRIPTION ||--o{ DISPENSING : "is dispensed as"
    DISPENSING ||--|{ DISPENSING_LINE : has
    LOT ||--o{ DISPENSING_LINE : supplies
    ITEM {
        bigint id PK
        varchar code UK
        varchar form_code
        boolean rx_only
        boolean contains_metal
        boolean visha
        boolean external_only
        varchar bought_unit_code
        varchar base_unit_code
        varchar dispensed_unit_code
    }
    LOT {
        bigint id PK
        bigint item_id FK
        varchar location_code FK
        varchar lot_no
        date expiry_date
        varchar state
        numeric unit_cost
        varchar source_type
        varchar source_id
        timestamptz retired_at
        varchar retired_by
        varchar retire_reason
    }
    STOCK_BALANCE {
        bigint lot_id PK
        numeric on_hand
    }
    STOCK_LEDGER {
        bigint id PK
        bigint lot_id FK
        varchar movement_type
        numeric qty
        varchar ref_type
        varchar ref_id
        bigint reverses_id UK
        varchar user_id
        timestamptz event_at
        timestamptz entered_at
        numeric unit_cost
        varchar posting_key
        int line_no
    }
    STOCK_COST {
        bigint item_id PK
        varchar location_code PK
        numeric average_cost
    }
```

Planned:

```mermaid
erDiagram
    SUPPLIER ||--o{ PURCHASE_ORDER : receives
    PURCHASE_ORDER ||--o{ GOODS_RECEIPT : "is received as"
    GOODS_RECEIPT ||--o{ LOT : creates
```
`SUPPLIER`, `PURCHASE_ORDER` and `GOODS_RECEIPT` are in the plan, but Q16 says no direct buying for now (conflict C10,
AHMS-170), so they may move or be dropped.

### billing
```mermaid
erDiagram
    PRICE_ITEM ||--o{ PRICE_VERSION : "is priced by"
    PRICE_ITEM ||--o{ CHARGE : "is charged as"
    PATIENT ||--o{ CHARGE : "is billed"
    INVOICE ||--o{ INVOICE_ITEM : has
    CHARGE |o--o| INVOICE_ITEM : "is invoiced as"
    CHARGE |o--o| CHARGE : "is reversed by"
    CHARGE {
        bigint id PK
        bigint patient_id
        bigint visit_id
        bigint admission_id
        varchar payer_type
        varchar source_module
        varchar source_id
        varchar idempotency_key UK
        varchar kind
        numeric qty
        numeric unit_price
        numeric amount
        bigint price_item_id
        boolean extra
        varchar status
        bigint invoice_id
        bigint reverses_charge_id UK
    }
    PAYMENT ||--o{ PAYMENT_ALLOCATION : "is split into"
    INVOICE ||--o{ PAYMENT_ALLOCATION : "is settled by"
    PAYMENT ||--o{ REFUND : "may be refunded by"
    INVOICE ||--o{ CREDIT_NOTE : "is corrected by"
    CASH_SESSION ||--o{ PAYMENT : takes
```
`CHARGE` is built (`V005`, [M12-billing](modules/M12-billing.md)); the other entities are planned. It carries its source module, source record and an idempotency key. `billing` never holds clinical notes.

### stores

Store stock, lots, movements and transfers are in the [stock engine](#pharmacy).

```mermaid
erDiagram
    HO_RECEIPT
```
`HO_RECEIPT` is the Head Office transfer note received at Store 1 (number, date, item, batch, expiry, quantity sent;
received and damaged entered by the keeper). Its link to `pharmacy.transfer` is decided in AHMS-145.

### mfg (manufacturing)
Raw lots should be `pharmacy.lot` rows at `S2` (state `QUARANTINE` until checked); decided in AHMS-24.
```mermaid
erDiagram
    RAW_MATERIAL ||--o{ RAW_LOT : "arrives as"
    RAW_LOT ||--o{ QC_CHECK : "is checked by"
    RECIPE ||--o{ RECIPE_LINE : lists
    RAW_MATERIAL ||--o{ RECIPE_LINE : "is used in"
    RECIPE ||--o{ PRODUCTION_BATCH : "is made by"
    PRODUCTION_BATCH ||--o{ BATCH_INPUT : draws
    RAW_LOT ||--o{ BATCH_INPUT : "is drawn as"
    PRODUCTION_BATCH ||--o{ BATCH_OUTPUT : yields
```

### sync
Built: `DEVICE` (`sync.device`, `V009`, [modules/sync-device.md](modules/sync-device.md)) and the temporary number map (`sync.temp_number_map`, `V013`, [api/temp-numbers.md](api/temp-numbers.md)). The rest is planned.

```mermaid
erDiagram
    DEVICE ||--o{ SYNC_BATCH : uploads
    SYNC_BATCH ||--o{ CHANGE_LOG : contains
    CHANGE_LOG ||--o{ CONFLICT : "may clash as"
    DEVICE ||--o{ TEMP_NUMBER_MAP : "issued temporary numbers"
    DEVICE_CURSOR {
        varchar device_id PK "a reference, not an FK until AHMS-155"
        bigint last_seq "every change up to here is settled"
    }
    IDEMPOTENCY {
        varchar device_id PK
        varchar idempotency_key PK
        bigint seq "unique per device"
        varchar status "APPLIED or REJECTED"
        varchar temp_number "of a refused registration"
        char payload_hash "SHA-256; the payload is never stored"
        timestamptz event_at
        timestamptz entered_at
    }
    DEVICE_CURSOR ||--o{ IDEMPOTENCY : "settled changes of"
    HELD_CHANGE {
        bigint id PK
        varchar device_id
        varchar idempotency_key "several rows may share it"
        bigint seq "several rows may share it"
        char copy_hash "unique with device and key"
        varchar author_id
        varchar sender_id
        varchar temp_number "of a held registration"
        jsonb sealed_copy "encrypted; cleared when applied"
        varchar status "OPEN, APPROVED, REFUSED or BY_AUTHOR"
    }
    DEVICE_CURSOR ||--o{ HELD_CHANGE : "held changes of"
```
Built (V007, AHMS-157): `DEVICE_CURSOR` and `IDEMPOTENCY` back the sync upload API ([sync-upload](api/sync-upload.md)).
`V015` (AHMS-248) lets `event_at` and `entered_at` be NULL only on an `INVALID_TIME` refusal (CHECK `idempotency_time_present_unless_invalid_time`), because a refused time can be beyond what PostgreSQL stores.
Built (`V044`, AHMS-273): `sync.idempotency.temp_number` keeps the temporary number of a refused registration. `sync.held_change` holds [sealed offline changes](api/sync-upload.md#held-changes-ahms-273) for review, never a readable payload. A row is unverified, so several may share a key or a number; only the same copy is stored once. Rows cannot be deleted, what was received cannot be rewritten, only an `OPEN` row can be settled, and the copy is kept while open or refused and cleared once applied. An administrator's approval or refusal settles the row with `settled_by`; an approval writes the `sync.idempotency` row under the author, a refusal writes none.
`SYNC_BATCH` and `CHANGE_LOG` stay planned; the upload keeps one row per change instead.

Built (V023, AHMS-28): `sync.conflict` holds both versions of a clash (`device_values`, `server_values` as JSON, which can contain personal data), its kind (`RECORD`, `STOCK`, `MONEY`) and the decision. Rows cannot be deleted, the two versions cannot be rewritten, and a stock or money clash can only be resolved as `CORRECTED` with a correction reference. `sync.device_edit` remembers each computer's own run of offline edits of a record; since `V042` (AHMS-273) with its author (`user_id`) and the latest change number (`last_seq`), and a row without them counts as no run. Uploads are ordered per author; `sync.device_cursor.last_seq` is still the number up to which every change of the device is settled. See [sync-conflicts](api/sync-conflicts.md).

Built (V018, AHMS-19): `sync.change_mark` (one row per record: `entity`, `entity_id`, `version`, `changed_at`; no record contents), the one-row `sync.change_counter` and `sync.change_version` (version and random token, to detect a restore) back the [sync pull API](api/sync-pull.md). `sync.mark_change` takes versions from the counter row, which stays locked until commit, so versions appear in commit order. Call it from a deferred trigger, so the counter is the last lock a transaction takes. Since `V036` (AHMS-256) a booking or visit (`opd.appointment`, `opd.visit`) also marks its patient, and since `V050` (AHMS-272) so does an admission (`ipd.admission`). `sync.ChangeMarks` (AHMS-272) calls the function outside a trigger, as a statement of its own that holds no other lock, for today's appointment patients and admitted patients.

### audit
```mermaid
erDiagram
    AUDIT_EVENT {
        bigint id PK
        timestamptz at
        varchar user_id "a reference, not an FK: rows never change"
        varchar device_id
        varchar ip_address
        varchar action
        varchar entity
        varchar entity_id
        char before_hash
        char after_hash
        json details "references only, no personal data"
        char prev_hash
        char hash UK
    }
    PRINT_LOG {
        bigint id PK
        bigint audit_event_id UK "the audit row of the same action; no FK, see V038"
        timestamptz at
        varchar user_id
        varchar document_code
        varchar output "PDF, CSV, PRINT"
        varchar language "en, si, ta"
        date from_date
        date to_date
        int row_count
    }
```
Built: `AUDIT_EVENT` (`V002`), `PRINT_LOG` (`V038`, AHMS-146). Hash rules are in [modules/audit.md](modules/audit.md).

## 3. Database-level integrity rules

The plan says each architectural rule needs a database constraint or transaction, application logic and an automated
test. "Built" means a migration on `dev` already enforces it. The Jira key is the task that builds it; the plan does
not map rules to tasks, so keys were chosen from the task titles and each owner checks theirs when the task starts.

| # | Rule | Enforced by | Jira |
|---|---|---|---|
| 1 | Audit rows are append-only; each row hashed with the previous one | **Built.** Triggers block UPDATE, DELETE, TRUNCATE; rights revoked; hash chain verified nightly | AHMS-131 |
| 2 | The app connects as a non-owner role with only SELECT and INSERT on the audit table | Separate database role | AHMS-45 |
| 3 | Usernames are unique whatever their case | **Built.** Unique index on `lower(username)` | AHMS-239 |
| 4 | Permission keys are dotted lowercase; one grant per role and permission; a user may hold several roles | **Built.** `CHECK`, composite primary keys | AHMS-118 |
| 5 | Every endpoint checks a permission that exists | Test, not a table rule | AHMS-126 |
| 6 | A user's ward scope for nurses is stored per user | New table and loader | AHMS-240 |
| 7 | Patient number is unique and permanent; likely duplicates are flagged, never merged automatically | **Built (V010)** for the unique, permanent PID: `UNIQUE` plus a trigger that blocks any change. **Built (V012)** for duplicates: flags in `patient.duplicate_flag`, decided by a reviewer, no merge | AHMS-46, AHMS-56 |
| 8 | Every readable number is unique, issued once, never reused; temporary offline numbers map to the permanent one on upload | `UNIQUE` columns; sequence service; mapping table | AHMS-149, AHMS-25 |
| 9 | A bed never has two active allocations at once, online or offline; released only by the discharge workflow | **Built (V048, AHMS-73):** exclusion constraint on allocation periods; released only by a discharge or a recorded move; concurrency test. The workflows are AHMS-91 and AHMS-127 | AHMS-73, AHMS-91, AHMS-127 |
| 10 | Inpatient orders stay blocked until allergy status is set | Application check on a stored status | AHMS-87, AHMS-103 |
| 11 | A skipped medication dose always has a reason | `CHECK` (skipped needs reason) | AHMS-103, AHMS-97 |
| 12 | A finalised clinical note is locked; changes add a version (`version`, `amends_id`); errors are voided with a reason, never deleted | Status `CHECK`, no update path, new row per amendment | AHMS-90 |
| 13 | A typed prescription cannot be dispensed until it is checked against the paper | Status column and check in the dispensing transaction. **Built (V051, AHMS-116):** only checked prescriptions can be saved and their lines cannot change; a dispensing is saved only for a waiting prescription (**Built, V063, AHMS-121**) | AHMS-116, AHMS-121 |
| 14 | Stock is never edited as a number; it changes only by ledger transactions against a batch or lot with an expiry date | **Built (V024)** for the ledger and balance: append-only triggers, `on_hand` written only by the ledger trigger, `CHECK` not below zero. **Built (V026, AHMS-75):** `StockService` is the only writer, with a test that says so | AHMS-72, AHMS-75 |
| 15 | Dispensing, the stock reduction and the charge are one transaction; an expired or unavailable batch cannot be dispensed, even by override | Transaction; `CHECK`/service on expiry. **Built (AHMS-75):** `StockService` refuses an expired or held lot, with no override. **Built (AHMS-121):** dispensing, movements and charges in `DispensingService`, one transaction | AHMS-121, AHMS-75 |
| 16 | Stock moves between locations only by a transfer document, sent then confirmed; transfers balance between locations | **Built (V034, AHMS-105):** `TRANSFER_OUT` at issue, `TRANSFER_IN` at receipt; what did not arrive usable is on `transfer_variance`; finished transfers cannot change | AHMS-105 |
| 17 | Count adjustments need approval before they change stock | Status on the count; approved adjustment posts a ledger entry | AHMS-109 |
| 18 | A raw-material lot is unusable in production until approved; oldest approved lot first | Status `CHECK` on the lot; FEFO query | AHMS-27, AHMS-35 |
| 19 | A production batch above the recipe's allowed loss needs a reason and a supervisor's review | `CHECK` on review fields | AHMS-32, AHMS-35 |
| 20 | A charge is unique per source module, source record and idempotency key; a retry never bills twice | **Built** (`V005`). Unique on (source module, source id, key) and on the key alone, so a key reused for another source is a conflict; `ChargeService.emit` returns the existing row | AHMS-154 |
| 21 | Finalised invoices and payments are never edited; corrections are refunds, reversals, credit notes | Status `CHECK`; no update path; separate tables | AHMS-115, AHMS-119, AHMS-135 |
| 22 | A payment's allocations never exceed the payment; an advance stays a liability until allocated | Transaction; `CHECK` on the allocated total | AHMS-119, AHMS-122 |
| 23 | A package session is consumed once and reduces the entitlement without creating new revenue | **Built** (`V056`, `V065`): unique session on `entitlement_usage`; the sessions of one day count as one; a trigger locks the entitlement and refuses a use beyond the sessions bought, outside its days, of a cancelled package, by another patient's session, or by one not completed or partial; uses are append-only. `EntitlementService` sells with one charge per request and records a use without one | AHMS-53, AHMS-69 |
| 24 | The cashier session records expected and counted amounts; closing waits for the upload | Columns; service check against pending sync | AHMS-138 |
| 25 | A change uploaded twice is recorded once; two edits of one record both survive as a conflict; money and stock are never overwritten automatically | **Built:** idempotency key (primary key `(device_id, idempotency_key)`, AHMS-157); conflicts (`V023`, AHMS-28): version check on `patient.update`, and CHECK `conflict_money_and_stock_need_a_correction` | AHMS-157, AHMS-28 |
| 26 | Each device has a registered short name; receipt and temporary numbers carry it so they never clash | **Built** (`V009`). `UNIQUE` short name, kept even after a device is revoked; at most one active ward main computer per department; only a hash of the device credential is stored | AHMS-155 |
| 27 | Retention periods are settings, and retention jobs act per record type | Settings rows (not seeded yet, added by AHMS-128); scheduled job | AHMS-128 |
| 28 | A setting is never deleted and its key, type and approval rule never change; only a clinical setting can have a pending value | **Built** (`V016`). Trigger and `CHECK`s on `core.setting` | AHMS-144 |
| 29 | Setting history is append-only | **Built** (`V016`). Triggers block UPDATE, DELETE, TRUNCATE | AHMS-144 |
| 30 | A clinical value is used only after a second person approves it | **Built.** Pending value kept apart from the value in force; service refuses the proposer | AHMS-144 |
| 31 | A patient has one open visit per day; a visit is never deleted and a finished one is not edited | **Built** (`V017`). Partial unique index and trigger on `opd.visit` | AHMS-84 |
| 32 | A doctor has one called patient at a time | **Built** (`V019`). Partial unique index on `opd.queue_token` | AHMS-89 |
| 33 | A user has one open password reset link; tokens are stored only as unique SHA-256 hashes; an ended session has a reason; a user with sign-in rows cannot be deleted | **Built** (`V020`). Partial unique index, unique and CHECK constraints, foreign keys without cascade | AHMS-123 |
| 34 | Role names are unique ignoring case; a role gives VIEW or FULL per store, once | **Built** (`V021`). Unique index on `lower(name)`, primary key and CHECK on `core.role_store_scope` | AHMS-141 |
| 35 | A work email is unique ignoring case; a disable reason only on a disabled user; role-change history cannot be changed or deleted | **Built** (`V022`). Unique index, CHECK constraint, trigger | AHMS-137 |
| 36 | An item's base unit and code never change; every default unit has a factor and the base unit's is 1. A lot's item, location, number, expiry and source never change | **Built** (`V024`). Triggers, deferred foreign keys, `CHECK` | AHMS-72 |
| 37 | A session is unlocked, locked or a waiting-room session | **Built** (`V025`). CHECK constraint on `core.auth_session.lock_state` | AHMS-257 |
| 38 | A raw material is stored in g or ml; its reorder level is not negative | **Built** (`V030`). Trigger and CHECK on `pharmacy.raw_material` | AHMS-21 |
| 39 | A lot is retired only when every movement on it is reversed and it is not blocked or rejected; a retired lot never changes and takes no movement | **Built** (`V031`). Triggers; `CHECK` for who, when and why | AHMS-268 |
| 40 | A medicine's cost is above zero, its selling price is not below cost, its name is unique ignoring case, a reorder level is not negative, and the form cannot change once stock or a transfer refers to the item | **Built** (`V032`). `CHECK`, unique index, trigger | AHMS-80 |
| 41 | Every export and print of a report is logged, and the log cannot be changed | **Built (V038, AHMS-146):** append-only triggers and `CHECK`s on `audit.print_log`; written in one transaction with the audit row | AHMS-146 |
| 42 | A recorded price is never edited or deleted; a waiting one is decided once, and never approved by its proposer; one waiting change per item | **Built** (`V052`). Trigger, `CHECK`s and a partial unique index | AHMS-86 |
| 43 | A Head Office store item's carton size is above zero | **Built** (`V053`). CHECK on `pharmacy.store1_item` | AHMS-142 |
| 44 | A dispensing and its lines are never changed or deleted; a prescription line is given in one dispensing only, from lots of its own medicine; prescription statuses move only forward | **Built** (`V063`, `V064`). Triggers and `CHECK`s; no line gets more than was prescribed, and a dispensed prescription is not sent back or marked entered in error | AHMS-121 |

Rule 14 and rule 15 meet offline dispensing, where two computers may dispense the last units. Stock never goes below
zero: `StockService` refuses the second upload as `INSUFFICIENT`, and the module that uploads it keeps both versions as
a `STOCK` conflict for a person to correct (AHMS-121, using AHMS-28).

## 4. Flyway

- **Location and tool.** `backend/src/main/resources/db/migration`, run at start-up. `ddl-auto=validate`. Flyway version is the one managed by the Spring Boot BOM.
- **Versioned scripts:** `V<NNN>__<snake_case_description>.sql`, three digits, ascending, no gaps by intent
  (`V001__baseline_schemas.sql`, `V003__core_identity.sql`). One concern per script. From `V002` on, a header comment
  names the Jira key and the reason (`V001` predates this rule and gives only the reason; it was AHMS-77 and, being
  applied, is not edited).
- **Never edit an applied migration.** A mistake is fixed by a new script (V004 corrects V003).
- **Number clashes.** Two branches can pick the same next number. Take the next free number when you rebase, and
  renumber before merge if a clash appears. After merge, a number is never changed.
- **Ownership.** A script creates and changes objects in its own schema only (the module that owns the schema).
  Cross-schema foreign keys follow the rule in [Schemas and ownership](#schemas-and-ownership). A schema is created
  only in `V001`; later scripts add tables.
- **Repeatable scripts:** `R__<schema>_<what>.sql`, for reference data that must be re-applied when the file changes
  (`R__core_permission_catalogue.sql`). Seeds that an admin may later change (role grants) insert only when absent, so
  admin changes survive (`R__core_role_defaults.sql`). Repeatable scripts never hold invented demo data.
- **Constraints belong in the migration.** Every rule in section 3 is a constraint or trigger where PostgreSQL can
  enforce it, plus a test that proves it (integration tests run against PostgreSQL in Testcontainers).
- **Risky changes.** A migration that can fail on existing data (a new unique index) says so in its header, and stops
  rather than merging data silently (V004).
- **Empty database.** A fresh clone must migrate an empty database to a working state with `./mvnw verify`.

## 5. Open points

| Point | Why it matters | Where recorded |
|---|---|---|
| **UUID keys (plan) or `bigint` identity keys (built)** | The plan card says "UUID keys"; V002, V003 and the identity code use `bigint`. Changing later means rewriting every key and foreign key, so it should be decided before more schemas arrive. | C26 (AHMS-242) |
| Pharmacy purchasing tables | `SUPPLIER`, `PURCHASE_ORDER`, `GOODS_RECEIPT` versus Q16 "no direct buying for now" | C10 (AHMS-170) |
| Number formats | Q8 is a standard default; the plan still shows `PAT-2027-00001` | C4 (AHMS-217), Q8 (AHMS-169) |
| Offline technology | Decides how audit and sync rows made offline join one chain | AHMS-98 |
| Plan names 14 modules but 13 schemas | Reporting reads; it has no schema | Resolved here |
