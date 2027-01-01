# AHMS-48 Treatment schema and therapy catalogue

Sources: Jira AHMS-48 (and AHMS-53, 61, 65, 69, which build on the tables); system plan (Treatment, Money); Q26
(answered: admin sets the values in settings). Prototype v10 could not be opened (it needs a sign-in), so the screen
follows the issue text and the price list screen.

## Choices

- **One migration for the nine tables the issue names.** Only rules that follow from the issues are in it. Left to the
  issue that owns them: cancelling and expiry of a package (AHMS-53), plan versions (AHMS-61), who gives a session and
  the clash rules (AHMS-65), pre-checks and the heat rule (AHMS-69).
- **Price:** a therapy points at a `THERAPY` item of the price list (AHMS-86) and stores no amount. The screen shows
  today's price. A charge keeps the price of its service date, so a price change reaches new charges only.
- **Limits 10 to 180 minutes and 1 to 4 staff** are given by the issue as what the form accepts: a `CHECK` and the
  request record.
- **Room type and oil** are reference lists (`therapy_room_type`, `therapy_oil`), seeded empty: the hospital's values
  are not known. **Temperature** is a column on the therapy. **Slot times** are the setting `ward.therapy_slot_times`,
  seeded unset and read by AHMS-65.
- **Permission:** `settings.edit`, full grant, as for the price list (Q26: admin sets it). No new key.
- **Offline:** needs a connection, like the price list.
- A therapy is never deleted, only made inactive, because plans and sessions point at it.

## Steps

1. `TreatmentSchemaIT`, one test per rule → verify: fails because the tables do not exist.
2. `V056__treatment_schema.sql`, the two lists and the setting → verify: `TreatmentSchemaIT`, `SettingSchemaIT` pass.
3. `TherapyCatalogueIT` (401, 403, 400, 409, happy path, price change) → verify: fails with 404.
4. `treatment` package: controller, service, records; `endpoint-permissions.txt` → verify: it passes with
   `EndpointRoleMatrixIT` and `EndpointGuardArchTest`.
5. `TherapiesPage.test.ts`, then the screen, route, menu and three locales → verify: lint, tests, build.
6. Docs and changelog; full `./mvnw verify`; browser check; review rounds; PR into `dev`.
