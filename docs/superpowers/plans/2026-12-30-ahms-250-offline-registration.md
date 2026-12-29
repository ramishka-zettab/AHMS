# AHMS-250: register a patient offline through the outbox

**Decision (user, 2026-12-30):** online saving stays as it is. The wizard queues only when the server cannot be
reached. This departs from the AHMS-156 design table (`OFFLINE_OK`: always the outbox), because a refused queued
entry cannot be corrected, while the wizard shows the server's field errors today.

**Accepted risk:** if the server saves and the reply is lost, the queued copy makes a second record. The duplicate
check that runs on upload flags it.

**When it queues:** the computer is set up and the user's store is open, and either the browser is offline, the
session is an offline one, or the direct call got no answer (no response, 502, 503, 504). Otherwise unchanged.

| Step | Verify |
|---|---|
| 1. Dropdown lists fall back to the pulled reference-data snapshot | `useReferenceList.test.ts` |
| 2. Wizard queues `patient.register` with a temporary number and shows it | `RegistrationPage.test.ts` |
| 3. Texts in en, si, ta | locale test |
| 4. Manual SC3 script and CHANGELOG | read against the screen |
| 5. Browser check: offline registration against a real backend, then upload | patient found once |

Not in scope: offline duplicate search, updating the saved screen once the number is permanent.
