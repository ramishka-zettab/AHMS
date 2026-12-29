# AHMS-100: doctor data for offline walk-in

Follows [the upload part](2026-12-30-ahms-100-offline-walkin-upload.md).

## Steps

1. `SyncSnapshot` in `sync`: a module's short list, sent in the pull's `snapshots.modules` → verify: `OpdDoctorsPullIT`.
2. `opd` sends active doctors, sessions and leave dates (no reason), only with `appointment.manage` → verify: same.
3. The computer stores each list, encrypted, and empties it on `null` → verify: `pull.test.ts`.

Not a change feed: the 12-month window would drop doctors. No migration.

A waiting count change resends the snapshots on the next pull; they are small.
