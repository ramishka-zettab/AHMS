# AHMS-155 Device registry: plan

Source: Jira AHMS-155 ([PLAN] Q4, Q30). Scope: backend only; the admin list UI needs the frontend and sign-in.

1. Migration `V009__sync_device.sql` (V005 to V008 are taken by billing, reference data, sync upload and ward assignment) → verify: `DeviceServiceIT` runs it and checks the constraints.
2. `UploadWarning.of` (4 h / 24 h) → verify: `UploadWarningTest`.
3. `DeviceService`: register (credential shown once, hash stored), list, revoke, authenticate, recordUpload, audit →
   verify: `DeviceServiceIT`, including a time-shifted clock for the warnings.
4. `/api/v1/devices` behind `settings.edit` and a property switch → verify: `DeviceControllerIT`,
   `DeviceControllerSwitchTest`, `EndpointGuardArchTest`.
5. Docs and CHANGELOG → verify: links resolve.

Decisions: no new permission key (`settings.edit`); thresholds as config until the settings module exists; the short
name stays reserved after revocation.
