# AHMS-247: duplicate-check weights and threshold in the settings screen

## Approach
Move the seven `patient.duplicate_rule` values into `core.setting` (AHMS-144), group `LIMITS`, keys
`limits.duplicate_*`, type `INTEGER`. The settings screen, history and audit then work with no new screen or endpoint.

- No versioned migration (so no number clash with open branches). The rows are added to
  `R__core_setting.sql`; each starts from the value in `patient.duplicate_rule` if there is one, else the old default.
  Repeatables run in description order, so on an empty database the table is still empty and the default applies; on an
  existing database the admin's value is copied. `ON CONFLICT DO NOTHING` keeps it from then on.
- The old table stays (nothing is dropped) and is no longer read.
- Sanity ranges: weights 0 to 1000, threshold 0 to 1000, name edits 0 to 10.

## Steps
1. Test: seed holds the seven keys, and copies existing values (`SettingSchemaIT`) -> verify: fails.
2. Test: a weight saved through the settings API changes the next duplicate check, with history and audit
   (`DuplicateSettingsIT`) -> verify: fails.
3. Seed rows, `SettingKeys`, `DuplicateCheckService` reads `SettingsService` -> verify: tests pass.
4. UI test: the screen shows the seeded labels in EN, SI, TA (labels read from the seed script) -> verify: fails
   before step 3's seed, passes after.
5. Docs and changelog -> verify: `./mvnw verify`, `npm run lint && npm test && npm run build`.

## What changed from the plan
The plan had no rule across settings. Review of PR #78 added one: a save that would leave the flag threshold above the
highest score two records can reach is refused (`DuplicateThresholdRule`, `validation.DuplicateThreshold`), because
duplicate detection would then be silently off. It is checked on the whole batch, and all seven duplicate settings are
locked so two admins cannot break it between them. The similar-name weight counts only when the name edit limit is
above 0. Values carried over from the old table are not checked until one of those settings is changed.
