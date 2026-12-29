# Sync: device registry

- **Jira epic:** AHMS-3 (M02 · Offline & sync core); built in AHMS-155
- **Sprint(s):** S2
- **Owner:** M3

## Purpose
Every computer that can work offline is registered with a short name (`REC1`, `PH1`). Offline numbers and the
ward-main-computer rule depend on that identity ([PLAN] Q4, Q30). The registry also gives each computer a secret
credential the sync upload API uses to know who is calling, and lets an admin revoke a lost or retired computer.

## Screens
The Sync screen (`/sync`, AHMS-31) lists every computer with its last upload and warning for a user with `settings.edit`. Registering and revoking have no screen there.

## API group
`/api/v1/devices`, all endpoints need `settings.edit`:
- `POST /` body `{ "shortName", "department", "wardMain" }` returns `201` with `{ "device": {...}, "credential": "..." }`.
  **The credential is shown only in this response**; the client stores it (AHMS-156) and sends it with every upload.
  `shortName` is 1 to 20 characters of `A-Z0-9` starting with a letter; `department` is 1 to 50 characters.
  `400 VALIDATION_FAILED` for bad input; `409 CONFLICT` when the name was ever used, or the department already has an
  active ward main computer.
- `GET /` every device (revoked ones too) by short name, each with `status`, `lastUploadAt` and `warning`
  (`NONE`, `WARNING`, `ALERT`). Never returns the credential or its hash.
- `POST /{id}/revoke` returns `204`; `404` unknown, `409` already revoked. The credential stops working at once.

**Switch.** The controller exists only when `ahms.sync.device.api.enabled=true` (default `false`; `true` in the `local`
and `test` profiles), the same as the audit viewer API. Sign-in now exists (AHMS-123), so a deployment may turn it on.

**For other modules (Java).** `DeviceService` is the `DeviceRegistry` bean: `isActive(shortName)` is what the sync
upload API (AHMS-157) checks before accepting a batch, and `recordUpload(shortName)` runs after each accepted batch and
clears the warnings. `authenticate(credential)` returns the active device that owns a credential (the upload API does
not use it yet; it identifies the caller by user and short name). Binding a device to the signed-in user is not part of
AHMS-155's criteria and is not built.

## Entities
`sync.device` (migration `V009__sync_device.sql`): `id`, `short_name` (unique), `department`, `is_ward_main`,
`status` (`ACTIVE`, `REVOKED`), `credential_hash`, `registered_by`, `registered_at`, `revoked_by`, `revoked_at`,
`last_upload_at`. See [database.md](../database.md).

## Rules
- The credential is 256 random bits, base64url. Only its SHA-256 is stored, so a database read does not reveal it.
- Rows are never deleted. A revoked device keeps its name, so old offline records stay unambiguous.
- At most one **active** ward main computer per department (the single-writer rule, Q30 default: the nurses' station
  computer). Revoke it to appoint another.
- A device silent for `offline.upload_warning` hours shows `WARNING`; for `offline.admin_alert` hours, `ALERT`. If the
  warning time is not below the alert time, only the alert shows. A device that never uploaded counts from its
  registration time; revoked devices show no warning.
- Registration and revocation are audited (`DEVICE_REGISTERED`, `DEVICE_REVOKED`), never with the credential.

## Settings used
`offline.upload_warning` (hours, seeded 4) and `offline.admin_alert` (hours, seeded 24), read each time the list is
requested, so a change applies without a restart.

## Offline mode
Registration and revocation need a connection. A computer keeps working offline with its stored credential; a
revoked credential is refused at the next upload.

## Charges emitted
None.

## Permissions
`settings.edit` for all endpoints (no new permission key).

## Open decisions
Q30 (which computer is the ward main) has a standard default, not yet approved (AHMS-223). `department` is free text
until reference data (AHMS-152) provides departments and wards.
