# AHMS-246: Number format settings screen

Jira: [AHMS-246](https://zettabv2.atlassian.net/browse/AHMS-246). Follow-up of AHMS-149 step 4.

## Goal
An admin screen (needs `settings.edit`) that lists every document type with its format, reset rule, last value and next number, edits a format with a live preview from the server, and shows the server's `validation.NumberFormat…` field errors in English, Sinhala and Tamil. The reset rule and the counter are shown but cannot be edited.

## Decisions
- The settings module (AHMS-144) is not built and `/admin/settings` is still a placeholder. The screen gets its own route `/admin/number-sequences` and menu entry ("Number formats"), the same way the reference data screen (AHMS-152) did. AHMS-144 can later group it under settings.
- Uses only the existing AHMS-149 admin API (`GET`, `PUT /{docType}`, `POST /{docType}/preview`). No backend change.
- The preview is asked for after the admin stops typing for `PREVIEW_DELAY_MS` (300 ms, a UI timing constant, not business data). An older answer that arrives after a newer request is ignored.
- A field error whose key the locale files do not have falls back to `validation.invalid`. A 403 shows `error.http.403`, a network failure `error.network`, anything else `error.unknown`.
- Sinhala and Tamil texts are drafts, like every other label so far (native-reader review is Q7).
- Requirement artifacts: not read. The Jira issue states the whole screen; [V10] cannot be read by unattended runs (see needs-human history for AHMS-118 and AHMS-235).

## Steps
1. `modules/number-sequences/types.ts` and `api.ts` (`list`, `changeFormat`, `preview`) with an api test on the URLs and bodies → verify: `npm test` api test passes.
2. `formatError.ts`: `formatErrorKey(error, hasKey)` maps an error to a locale key → verify: unit tests for each case pass.
3. Locale keys in en/si/ta: `menu.numberSequences`, `numberSequences.*`, `validation.NumberFormatLength|Counter|Token|Characters|YearRequired` → verify: `locales.test.ts` passes.
4. `NumberSequencesPage.vue` with component tests: lists rows; edit shows reset rule read-only and no counter input; typing asks for a preview and shows the next number; a 400 preview or save shows the translated field error; save calls `changeFormat` and reloads → verify: component tests pass (written first, seen failing).
5. Route and menu entry with `settings.edit`; `roles.test.ts` lists the new item for roles with `settings.edit` → verify: router/menu/role tests pass.
6. Docs: `docs/number-sequences.md` (screen exists), `CHANGELOG.md` → verify: read back.
7. `npm run lint`, `npm test`, `npm run build` → verify: all pass, output read.
