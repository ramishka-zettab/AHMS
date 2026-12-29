# AHMS-256: apply pulled changes to the local store

Finishes AHMS-19 step 3. Sources: Jira AHMS-19/256, [PLAN] "Offline & print" and Q3 (standard default, AHMS-161 not answered),
[sync-pull](../../api/sync-pull.md), AHMS-156 design. [V10] and [V9] were not opened (no screen in scope).

## Decisions
- Pull after the upload run, on sign-in, unlock and reconnect. No timer: the plan names none, and polling would keep a session alive.
- No pull while the signed-in user has entries waiting, so their own unsent work is not overwritten.
- A page and its cursor are written in one transaction. The cursor and the snapshots are encrypted records of that user (no new IndexedDB version).
- To drop records older than `window.from`, each change carries `changedAt` (additive), kept readable beside the encrypted row.
  `reset` and pruning touch only pulled rows.
- Window: visits and appointments mark the patient as changed (`V036`), so a patient seen or booked stays in the window.
  Admissions do not exist yet, and there is only one entity group, so no group setting is added.

## Steps
1. Server: `changedAt` on a change → verify: `SyncPullIT`.
2. Server: `V036` triggers and backfill for visits and appointments → verify: `SyncPullIT`, old patient returns after a booking and after a visit.
3. Client: `applyPage` (reset, upsert, snapshots, cursor, prune) → verify: unit tests.
4. Client: puller (loop, gating, author's token only, lock) → verify: unit tests.
5. Trigger after upload → verify: unit test.
6. Two Chrome profiles converge → verify: `npm run test:offline`.
7. Docs and changelog.
