# M01 · Identity and administration (settings)

- **Jira epic:** AHMS-2 (M01)
- **Sprint(s):** S1
- **Owner:** M1

## Purpose
The shared administration foundation: who may do what, and the values the hospital may change. This page covers the
settings part (AHMS-144): every limit, rate and rule an admin may change is one typed row, read at runtime, changed on
one screen, with history and an audit row for each change. Permissions are in
[rbac-permissions](../security/rbac-permissions.md).

## Screens
| Screen | Who | Does |
|---|---|---|
| `/admin/settings` | `settings.edit` (Admin) | Change settings by section, see each one's history |
| `/login`, `/reset-password` | everyone | Sign in; set a password from a one-time link ([auth API](../api/auth.md)) |
| `/account/password` | every signed-in user | Change your own password (from the user menu) |
| `/clinical-settings` | `settings.clinical.approve` (Doctor) | Approve or reject a waiting clinical value |

## API group
`/api/v1/admin/settings` and `/api/v1/clinical-settings`: [API contract](../api/settings.md).

Java, for other modules: `com.zettab.ahms.settings.SettingsService`.

## Entities
`core.setting` and `core.setting_history` ([database](../database.md)), migration `V016`, seed `R__core_setting.sql`.

## Rules
- A setting has a fixed key, type and bounds. A row is never deleted; its key, type and approval rule never change.
- A value that is set cannot be emptied again.
- A batch save is all or nothing. A row changed by someone else since it was read is a conflict, not overwritten.
- **History** holds the readable values and is append-only. The **audit log** holds the key, the action and SHA-256
  hashes of the values, never the values.
- **Clinical approval.** Round times, the vitals interval and meal times are used only after a second person approves
  them. A new value waits as *pending*; the approved value stays in force meanwhile. The person who proposed a value
  cannot approve it (403), but may reject (withdraw) it if they hold the approval key. A seeded proposal has no proposer, so any holder of the key
  may approve it. Sending the waiting value again changes nothing. Sending the value in force while another value is
  waiting replaces the waiting one, and it still needs approval.
- The permission `settings.clinical.approve` belongs to the Doctor role by default. An admin may grant it to others.

## Settings used
The seed. "Unset" means the issue gave no value, so none was invented. Defaults are proposals to be confirmed by the
hospital (AHMS-50). Ranges are sanity bounds, not policy (for text: length; for times: number of entries). The Sinhala
and Tamil labels are draft wording for the hospital's language reviewer.

| Key | Type | Default | Range | Unit |
|---|---|---|---|---|
| `hospital.name` | TEXT | unset | 1 to 200 | |
| `hospital.registration_number` | TEXT | unset | 1 to 100 | |
| `hospital.address` | TEXT | unset | 1 to 500 | |
| `hospital.phone` | TEXT | unset | 1 to 40 | |
| `hospital.email` | EMAIL | unset | 3 to 254 | |
| `hospital.logo` | DOCUMENT | unset, cannot be set yet: there is no logo upload | | |
| `money.currency` | TEXT | LKR | 3 | |
| `money.tax_rate` | DECIMAL | 0 | 0 to 100 | percent |
| `money.rounding` | DECIMAL | 1 | 0.01 to 1000 | money |
| `money.consultation_price_item` | INTEGER | unset | price-list item id | |
| `money.consultation_follow_up_price_item` | INTEGER | unset | price-list item id | |
| `money.non_paying_charges_<kind>` (7: `bed`, `meals`, `therapy`, `pharmacy`, `service`, `package`, `oil`; [M12](M12-billing.md#settings-used)) | CHOICE: `YES`, `NO` | unset (charges nothing) | | |
| `security.idle_timeout` | INTEGER | 15 | 1 to 480 | minutes |
| `security.session_max_length` | INTEGER | 12 | 1 to 168 | hours |
| `security.mfa` | CHOICE: `ALL`, `ADMIN_CASHIER`, `OPTIONAL` | unset | | |
| `security.password_min_length` | INTEGER | 10 | 8 to 128 | characters |
| `security.reset_link_validity` | INTEGER | 30 | 5 to 1440 | minutes |
| `security.lockout_attempts` | INTEGER | unset: **nobody is locked out** | 3 to 20 | times |
| `security.access_token_lifetime` | INTEGER | 15 | 1 to 60 | minutes |
| `security.document_link_validity` | INTEGER | 5 | 1 to 60 | minutes |
| `ward.round_times` (clinical) | TIME_LIST | pending 06:00, 10:00, 14:00, 18:00, 22:00 | 1 to 24 | |
| `ward.vitals_interval` (clinical) | INTEGER | pending 4 | 1 to 24 | hours |
| `ward.meal_times` (clinical) | TIME_LIST | unset | 1 to 8 | |
| `ward.therapy_slot_times` ([M10](M10-treatment.md#therapy-defaults)) | TIME_LIST | unset | 1 to 48 | |
| `ward.therapy_buffer` ([M10](M10-treatment.md#settings-used)) | INTEGER | 15 | 0 to 120 | MINUTES |
| `ward.therapy_same_sex` ([M10](M10-treatment.md#settings-used)) | CHOICE | YES | YES, NO | |
| `ward.heat_bp_systolic_min` (clinical, [M10](M10-treatment.md#settings-used)) | INTEGER | unset | 1 to 300 | mmHg, in the label |
| `ward.heat_bp_systolic_max` (clinical, [M10](M10-treatment.md#settings-used)) | INTEGER | unset | 1 to 300 | mmHg, in the label |
| `ward.heat_bp_diastolic_min` (clinical, [M10](M10-treatment.md#settings-used)) | INTEGER | unset | 1 to 300 | mmHg, in the label |
| `ward.heat_bp_diastolic_max` (clinical, [M10](M10-treatment.md#settings-used)) | INTEGER | unset | 1 to 300 | mmHg, in the label |
| `limits.discount_auto_approve` | DECIMAL | 10 | 0 to 100 | percent |
| `limits.price_change_approval` | DECIMAL | 30 | 0 to 100 | percent |
| `limits.minimum_advance` | DECIMAL | 1000 | 0 to 10000000 | money |
| `limits.cashier_difference_alert` | DECIMAL | 1000 | 0 to 10000000 | money |
| `limits.expiry_warning` | INTEGER | 90 | 1 to 1095 | days |
| `limits.grn_min_shelf_life` | INTEGER | 180 | 0 to 1825 | days |
| `limits.production_loss` | DECIMAL | 10 | 0 to 100 | percent |
| `limits.count_tolerance_labelled` | DECIMAL | 0 | 0 to 100 | percent |
| `limits.count_tolerance_raw` | DECIMAL | 2 | 0 to 100 | percent |
| `limits.default_advance` | DECIMAL | 30 | 0 to 100 | percent |
| `limits.token_slot` | INTEGER | 10 | 1 to 240 | minutes |
| `limits.late_arrival` | INTEGER | 15 | 0 to 240 | minutes |
| `limits.document_max_size` | INTEGER | 10 | 1 to 20 | MB |
| `limits.follow_up_window` | INTEGER | unset | 1 to 3650 | days |
| `limits.duplicate_same_name` | INTEGER | 55 | 0 to 1000 | points |
| `limits.duplicate_similar_name` | INTEGER | 30 | 0 to 1000 | points |
| `limits.duplicate_same_dob` | INTEGER | 30 | 0 to 1000 | points |
| `limits.duplicate_same_phone` | INTEGER | 40 | 0 to 1000 | points |
| `limits.duplicate_same_nic` | INTEGER | 70 | 0 to 1000 | points |
| `limits.duplicate_flag_threshold` | INTEGER | 30 | 0 to 1000 | points |
| `limits.duplicate_name_max_edits` | INTEGER | 2 | 0 to 10 | letters |
| `limits.shelf_life_<kind>` (10: `bark`, `roots`, `seeds`, `powder`, `oil`, `milk`, `ghee`, `resin`, `binder`, `fresh_leaves`) | INTEGER | unset (Q22) | 1 to 3650 | days |
| `limits.medicine_conversion_max` | INTEGER | 500 | 1 to 100000 | base units in one bought unit |
| `limits.household_measures_in_orders` | CHOICE | NO | YES, NO (clinical approval) | |
| `limits.package_validity` ([M10](M10-treatment.md#settings-used)) | INTEGER | unset (Q26) | 1 to 3650 | days |
| `limits.package_cancel_window` | INTEGER | unset (Q26) | 0 to 3650 | days |
| `limits.package_nearly_used` | INTEGER | 2 | 0 to 100 | times |
| `offline.upload_warning` | INTEGER | 4 | 1 to 168 | hours |
| `offline.admin_alert` | INTEGER | 24 | 1 to 720 | hours |
| `offline.history_months` | INTEGER | 12 | 1 to 120 | months |

Payment methods are not here: they are a reference-data list ([reference-data](../reference-data.md)). The visit
service reads the two consultation price items and the follow-up window ([M04](M04-opd.md)). The
[sync pull](../api/sync-pull.md) sends the values in force to computers (of `security.*` only the idle timeout) and
reads `offline.history_months` to decide what else to send. Sign-in reads the `security.*` settings (AHMS-123,
[auth API](../api/auth.md)). The duplicate patient check reads the `limits.duplicate_*`
values (AHMS-247): a pair is flagged when its points reach the threshold, and a change applies to the next check, not
to flags already raised. A save that would put the threshold above the highest reachable score, max(same name, similar
name) + date of birth + mobile + NIC points (similar name counts only when the name edit limit is above 0), is refused.
A value carried over from the old table is not checked until one of those seven settings is changed. Changing any other
setting has no other effect until its own task connects it.

The [device list](sync-device.md) reads `offline.upload_warning` and `offline.admin_alert` (AHMS-254) each time it is
requested. A warning time not below the alert time is accepted; only the alert then shows.

### Adding a setting
1. Add the row to `R__core_setting.sql` with all three labels and sensible bounds. Do not invent a value: leave it
   unset unless the requirement gives one. The script is insert-only, so changing a row already seeded has no effect on
   an existing database; that needs a new versioned migration.
2. Add the constant to `SettingKeys` (a test compares it with the seed).
3. A new group or type also needs a migration for the database `CHECK`, and the screen.

### Reading a setting
```java
BigDecimal limit = settings.decimal(SettingKeys.LIMITS_DISCOUNT_AUTO_APPROVE)
    .orElseThrow(...);   // decide what "not set" means, and fail safe
```
`text` (TEXT, EMAIL, CHOICE), `integer`, `decimal` and `times` each return an `Optional` of the value **in force**,
never the pending one. An unknown key or the wrong type throws: it is a programming error.

**Unset** means the hospital has not decided. The reader must take the safe side (for example: no automatic discount
approval, or refuse the action and say the setting is missing), never substitute a number of its own.

### Cache
Values are held in one in-memory copy, dropped when a change commits, so the next read sees it. This relies on the
application running as one instance; a second instance would need a shared invalidation. A value changed directly in
the database is seen after a restart.

## Offline mode
The settings screens need a connection; saving is off while offline.

## Charges emitted
None.

## Permissions
`settings.edit` (settings and history) and `settings.clinical.approve` (clinical sign-off). No data scope: settings
are hospital-wide.

## Open decisions
Real values, including the unset ones and the clinical times (AHMS-50).
