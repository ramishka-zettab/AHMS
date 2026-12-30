# Settings API (AHMS-144)

Rules and the list of keys: [M01 identity](../modules/M01-identity.md). Errors use the shape in
[conventions](conventions.md).

## Setting

```json
{
  "key": "money.tax_rate", "group": "MONEY", "type": "DECIMAL",
  "value": "0", "unit": "PERCENT", "min": 0, "max": 100, "choices": [],
  "labels": { "en": "Tax rate", "si": "...", "ta": "..." },
  "requiresClinicalApproval": false, "pendingValue": null, "pendingAt": null,
  "updatedAt": null, "lockVersion": 0
}
```

`value` and `pendingValue` are text; a missing one is `null`. `min` and `max` are numbers or `null`. `value` is the
value in force. The clinical API also sends `pendingByMe`: true when the caller proposed the waiting value.

## Calls

| Call | Permission | Result |
|---|---|---|
| `GET /api/v1/admin/settings` | `settings.edit` | all settings, ordered by group then screen order |
| `PUT /api/v1/admin/settings` | `settings.edit` | saves a batch; returns all settings |
| `GET /api/v1/admin/settings/{key}/history` | `settings.edit` | newest first, at most 100; unknown key `404` |
| `GET /api/v1/clinical-settings` | `settings.clinical.approve` | the clinical settings |
| `POST /api/v1/clinical-settings/{key}/approve` | `settings.clinical.approve` | puts the pending value in force; returns the row |
| `POST /api/v1/clinical-settings/{key}/reject` | `settings.clinical.approve` | drops the pending value; returns the row |

### Save

```json
{ "changes": [ { "key": "money.tax_rate", "value": "2.5", "lockVersion": 0 } ] }
```

One to 100 entries, each key once, all or nothing. A clinical setting's new value becomes `pendingValue`. A value that
is unchanged does nothing. Values are trimmed and stored in one plain form (`10.50` becomes `10.5`; times
`06:00,14:00`).

### Approve and reject

Body `{ "lockVersion": 3 }`: the version the clinician saw.

### History entry

`{ "action", "oldValue", "newValue", "changedBy", "changedAt" }`. `action` is `CHANGED`, `PROPOSED`, `APPROVED` or
`REJECTED`. `oldValue` is the value in force before; `newValue` is the value changed to, proposed, approved or
rejected. `changedBy` is a user id.

## Errors

| Status | When |
|---|---|
| `400 VALIDATION_FAILED` | a value or the body is not acceptable; `field` is the setting key (or the body path), never the value |
| `401`, `403` | not signed in; missing permission, or approving your own proposal |
| `404` | unknown key on history; unknown or non-clinical key on approve or reject |
| `409` | the row changed since it was read (`lockVersion`), or nothing is pending |

Field message keys: `validation.NotBlank` (a set value cannot be emptied), `Range` (number outside bounds), `Size`
(too long, or too many times), `TooShort`, `Email`, `SettingNumber` (not a plain number; money has at most two
decimals), `SettingTimes` (`HH:mm`, ascending, no repeats), `UnknownCode` (not one of the choices, or unknown key),
`DuplicateThreshold` (see below), `SettingNotEditable` (a document; there is no upload for settings yet), `validation.invalid` (the same key sent twice).

`validation.DuplicateThreshold`: a save that changes `limits.duplicate_flag_threshold`, a duplicate-check weight or
`limits.duplicate_name_max_edits` is refused when, with the whole batch applied, the threshold is higher than the
highest score two records can reach: max(`same_name`, `similar_name`) + `same_dob` + `same_phone` + `same_nic`, where
`similar_name` counts only if `name_max_edits` is above 0. `field` is the threshold if the batch changes it, else the
changed weights (and the edit limit, if it was set to 0).
