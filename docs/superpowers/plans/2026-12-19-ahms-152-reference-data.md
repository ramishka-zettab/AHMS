# AHMS-152 Reference data service and admin UI: plan

Goal: dropdown lists in the database with en/si/ta labels, a cached API, and an admin screen.

Decisions (made without the user, autonomous mode):
- Generic `ref_list` + `ref_item` with label columns (`label_en` required, `label_si`/`label_ta` nullable, fallback to English) rather than a label-per-locale table: three fixed languages, simpler reads.
- Items keyed by a permanent code; a trigger blocks code change and delete (other tables store the code, so a foreign key cannot protect it).
- Lists are created by migration, items are admin-managed. The seed is repeatable and insert-only (`ON CONFLICT DO NOTHING`), like the role defaults, so admin edits survive.
- Status lifecycles are not seeded: they are code state machines.
- Reads: any signed-in user (`@PublicEndpoint`; the chain already refuses anonymous). Writes: existing `settings.edit` key, so the permission catalogue is untouched.
- Cache: in-memory snapshot, rebuilt after a committed change; `version` = hash of content, served as `ETag`.

Steps and checks:
1. Migration `V006` + seed → `ReferenceDataIT` (seed, trigger, format).
2. Service and controllers → `ReferenceDataIT` (read, 401/403, validation, 409, 404, 405, ETag 304, audit rows), `EndpointGuardArchTest`, `RefSnapshotTest`.
3. Frontend api, labels, `useReferenceList`, admin page, route and menu → vitest (labels, api, page), lint, build.
4. Docs: `docs/reference-data.md`, CHANGELOG.

## What changed from the plan
The migration is `V006`, not `V005`: AHMS-154 took `V005` on `dev` first. The page lives in `frontend/src/modules/reference-data` to match the audit module. Review rounds also added: audit id length limits (list key 50, code 49), an atomic cache refresh and weak-ETag handling.
