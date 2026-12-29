# AHMS-251 Walk-in token button after registration

**Spec:** Jira AHMS-251 (token button; the profile button was done in PR #71, the appointment button waits for AHMS-96).

1. Registration success screen: enable the token button for `appointment.manage` + `patient.view`; open `/walk-in?patient=<id>` → verify: `RegistrationPage.test.ts`
2. Walk-in screen: load and choose that patient, drop the id from the address, keep the user's own choice if made first → verify: `OpdPages.test.ts`
3. Correct the "not available yet" note in the three languages; changelog → verify: `locales.test.ts`, lint, tests, build, browser check

Only the numeric id is passed, as in the profile route. The server checks both permissions on every call.
