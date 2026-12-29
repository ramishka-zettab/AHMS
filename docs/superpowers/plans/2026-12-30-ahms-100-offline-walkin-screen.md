# AHMS-100: offline walk-in screen

Follows [the doctor data part](2026-12-30-ahms-100-offline-doctor-data.md).

## Steps

1. Offline, the screen reads patients, waiting registrations and doctors from the computer → verify: `OfflineWalkIn.test.ts`.
2. It gives a token `W-<computer>-nnn`, queues `opd.walk-in` and shows the slip → verify: same, and in a browser.
3. No second token while a patient's walk-in waits to upload → verify: same.
4. Days are counted in hospital time, not the computer's clock zone → verify: the test's clock differs between the two.

Quick registration offline is left to AHMS-250 (offline registration).
