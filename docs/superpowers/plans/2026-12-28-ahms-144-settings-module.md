# AHMS-144: Settings module (typed settings, history, UI)

Jira: https://zettabv2.atlassian.net/browse/AHMS-144. Sources read: the issue, [PLAN] Decisions note and answers, [V10] `admin-settings`.

**Goal:** every limit, rate and rule an admin may change is one typed row in `core.setting`, read at runtime through
`SettingsService`, changed on one screen, with history and an audit row per change.

## Decisions

1. **Clinical settings** (`requires_clinical_approval`): round times, vitals interval, meal times. [PLAN]: "clinical defaults
   need a doctor's approval before use". So their seeded default is a *pending* value; the value in force stays unset until approved.
   A later change is pending too, and the old approved value stays in force meanwhile.
2. **Who approves:** new permission `settings.clinical.approve`, default role DOCTOR (full). The person who proposed a value cannot
   approve it ([V10]: "A second clinician must sign it off"). Admin can grant the key to another role.
3. **No invented values.** Lockout count, MFA policy, meal times and the hospital's own details have no value in the issue: seeded unset.
   Readers get `Optional.empty()`; the task that uses the value decides what unset means and must fail safe.
4. **Payment methods** stay in reference data (AHMS-152, already admin-editable with `settings.edit`). A second list would drift. The
   Money section links to that screen.
5. **Logo:** the key exists (type `DOCUMENT`) but cannot be set until private file storage exists (AHMS-63).
6. **Currency** is a setting (domain rule 13): `money.currency`, default LKR.
7. **Audit** details hold the setting key and action only; before/after go in as hashes. The readable values are in `core.setting_history`.
8. Validation ranges are sanity bounds, not policy. Seeded defaults carry `source` = proposed default, to be confirmed in AHMS-50.
9. Cache: one in-memory snapshot, dropped after commit. The app runs as one instance (modular monolith).

## Data model: `V016__core_setting.sql`, seed `R__core_setting.sql`

`core.setting`: `id`, `setting_key varchar(80) UNIQUE` (`^[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*)+$`), `group_code varchar(20)` CHECK
(HOSPITAL, MONEY, SECURITY, WARD, LIMITS, OFFLINE), `sort_order int`, `value_type varchar(20)` CHECK (TEXT, EMAIL, INTEGER, DECIMAL,
CHOICE, TIME_LIST, DOCUMENT), `value varchar(1000)` null = unset, `unit varchar(20)` null (PERCENT, MONEY, MINUTES, HOURS, DAYS, TIMES, CHARACTERS),
`min_value numeric`, `max_value numeric` (number types: the value; TEXT/EMAIL: length; TIME_LIST: number of entries), `choices varchar(400)`
comma-separated, only and always for CHOICE, `label_en` NOT NULL, `label_si`, `label_ta`, `requires_clinical_approval boolean`,
`pending_value`, `pending_by`, `pending_at`, `source`, `updated_by`, `updated_at`, `created_at`, `lock_version`.
Checks: pending only when `requires_clinical_approval`; `pending_by`/`pending_at` null when `pending_value` is null; min <= max.
Trigger: no DELETE; `setting_key`, `value_type` and `requires_clinical_approval` cannot change.

`core.setting_history` (append-only, trigger refuses UPDATE, DELETE and TRUNCATE): `id`, `setting_id` FK, `action` CHECK (CHANGED, PROPOSED,
APPROVED, REJECTED), `old_value`, `new_value`, `changed_by` FK `core.app_user`, `changed_at`. Index on (`setting_id`, `id`).

V016 also adds the permission and grants it to an **existing** DOCTOR role, because `R__core_role_defaults.sql` only grants to roles it creates.
On an empty database that part does nothing and the seeds do it.

### Seed

| Key | Type | Default | Min | Max | Unit |
|---|---|---|---|---|---|
| hospital.name / registration_number / address / phone | TEXT | unset | 1 | 200 / 100 / 500 / 40 | |
| hospital.email | EMAIL | unset | 3 | 254 | |
| hospital.logo | DOCUMENT | unset | | | |
| money.currency | TEXT | LKR | 3 | 3 | |
| money.tax_rate | DECIMAL | 0 | 0 | 100 | PERCENT |
| money.rounding | DECIMAL | 1 | 0.01 | 1000 | MONEY |
| security.idle_timeout | INTEGER | 15 | 1 | 480 | MINUTES |
| security.mfa | CHOICE: ALL, ADMIN_CASHIER, OPTIONAL | unset | | | |
| security.password_min_length | INTEGER | 10 | 8 | 128 | CHARACTERS |
| security.reset_link_validity | INTEGER | 30 | 5 | 1440 | MINUTES |
| security.lockout_attempts | INTEGER | unset | 3 | 20 | TIMES |
| ward.round_times (clinical) | TIME_LIST | pending 06:00,10:00,14:00,18:00,22:00 | 1 | 24 | |
| ward.vitals_interval (clinical) | INTEGER | pending 4 | 1 | 24 | HOURS |
| ward.meal_times (clinical) | TIME_LIST | unset | 1 | 8 | |
| limits.discount_auto_approve | DECIMAL | 10 | 0 | 100 | PERCENT |
| limits.price_change_approval | DECIMAL | 30 | 0 | 100 | PERCENT |
| limits.minimum_advance | DECIMAL | 1000 | 0 | 10000000 | MONEY |
| limits.cashier_difference_alert | DECIMAL | 1000 | 0 | 10000000 | MONEY |
| limits.expiry_warning | INTEGER | 90 | 1 | 1095 | DAYS |
| limits.grn_min_shelf_life | INTEGER | 180 | 0 | 1825 | DAYS |
| limits.production_loss | DECIMAL | 10 | 0 | 100 | PERCENT |
| limits.count_tolerance_labelled | DECIMAL | 0 | 0 | 100 | PERCENT |
| limits.count_tolerance_raw | DECIMAL | 2 | 0 | 100 | PERCENT |
| limits.default_advance | DECIMAL | 30 | 0 | 100 | PERCENT |
| limits.token_slot | INTEGER | 10 | 1 | 240 | MINUTES |
| limits.late_arrival | INTEGER | 15 | 0 | 240 | MINUTES |
| offline.upload_warning | INTEGER | 4 | 1 | 168 | HOURS |
| offline.admin_alert | INTEGER | 24 | 1 | 720 | HOURS |

## API contract

`SettingView`: `{key, group, type, value, unit, min, max, choices: string[], labels: {en, si, ta}, requiresClinicalApproval, pendingValue,
pendingAt, updatedAt, lockVersion}`. Values are strings; missing ones are `null`.

| Call | Permission | Result |
|---|---|---|
| `GET /api/v1/admin/settings` | `settings.edit` | `SettingView[]`, ordered by group, then `sort_order` |
| `PUT /api/v1/admin/settings` body `{changes:[{key, value, lockVersion}]}` | `settings.edit` | all or nothing; returns the full `SettingView[]` |
| `GET /api/v1/admin/settings/{key}/history` | `settings.edit` | newest first, at most 100: `{action, oldValue, newValue, changedBy (user id), changedAt}` |
| `GET /api/v1/clinical-settings` | `settings.clinical.approve` | clinical `SettingView[]` plus `pendingByMe: boolean` |
| `POST /api/v1/clinical-settings/{key}/approve` and `/reject` body `{lockVersion}` | `settings.clinical.approve` | the updated row |

400 `VALIDATION_FAILED` names the setting key as `field`, never the value. Keys: `validation.NotBlank`, `Range`, `Size`, `Email`, `UnknownCode` (choice or
setting not known), `SettingNumber`, `SettingTimes` (HH:mm, ascending, no repeats), `SettingNotEditable` (DOCUMENT). An empty change list and a key sent
twice are 400. A stale `lockVersion` is 409, also when approving, so a doctor approves exactly the value they saw. Approving with nothing pending is 409.
Approving your own proposal is 403. An unchanged value is a no-op (no history, no audit). Values are trimmed and stored in one plain form (`10.50` -> `10.5`).
A blank value is refused: a setting that has a value cannot be emptied.

Java API for other modules: `SettingsService` with `text(key)`, `integer(key)`, `decimal(key)`, `times(key)`, each an `Optional` of the value **in force**,
never the pending one; an unknown key or wrong type throws (programming error). `SettingKeys` holds the key names as constants.

## Steps

1. Schema, triggers, seed, permission -> verify: `SettingSchemaIT` (each constraint, trigger, seeded rows), `IdentitySchemaIT` with 48 keys.
2. `SettingValue` parsing and validation -> verify: `SettingValueTest`.
3. `SettingsService` with cache -> verify: IT that a change is visible at once, and after a rollback the old value stays.
4. Admin API -> verify: `SettingsApiIT`: 401, 403 with one `ACCESS_REFUSED` row, 400 per rule, 409, happy path, history and audit rows, atomic batch.
5. Clinical approval -> verify: `ClinicalSettingsApiIT`: pending is not in force; approve; reject; own proposal 403; stale 409; admin without the key 403.
6. Settings screen `/admin/settings`: sections, only changed values sent, confirm dialog with before -> after, "waiting for a doctor" note, history,
   saving off while offline -> verify: Vitest.
7. Approval screen `/clinical-settings` (menu "Clinical settings") -> verify: Vitest and role menu tests.
8. Docs: `docs/modules/M01-identity.md`, `docs/database.md`, `docs/security/rbac-permissions.md`, `docs/api/settings.md`, CHANGELOG.

## Out of scope

Making existing modules read these settings (AHMS-123 login, sync warning hours, `NonPayingChargePolicy`), logo upload (AHMS-63), real values (AHMS-50).
