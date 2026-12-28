# AHMS-19: sync pull, server side

Scope agreed with the owner on 2026-12-28: server side now; client apply and the two-client test follow AHMS-156. Until the window can use visits, admissions and appointments (AHMS-256), it is "patient registered or changed in the last N months".

1. Commit-ordered change marks for patients (`V018`) → verify: a change committing late is still pulled.
2. `GET /api/v1/sync/changes`, paged, with an opaque cursor → verify: only changes since the cursor; no loss across pages.
3. Scope through `SyncRecordFeed` → verify: no patient row without a full `patient.view`.
4. `offline.history_months` setting → verify: changing it changes what is sent.
5. Reference data and settings snapshots → verify: resent only on change.
