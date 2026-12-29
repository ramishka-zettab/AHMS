# AHMS-100: offline quick registration

Follows [the offline screen part](2026-12-30-ahms-100-offline-walkin-screen.md).

## Steps

1. Send the registration rules to computers of users with `patient.create` → verify: `RegistrationRulesPullIT`.
2. Offline, or with no answer from the server, quick registration is queued under a temporary number → verify:
   `OfflineWalkIn.test.ts`.
3. Nothing is queued that the server would refuse for a required field, phone length or missing guardian → verify: same.
