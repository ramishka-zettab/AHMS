# AHMS-69 · Session record

Jira: https://zettabv2.atlassian.net/browse/AHMS-69. Builds on AHMS-53 (`V065`) and AHMS-65 (`V067`).

**Done when:** SC12 passes, and session charges are idempotent (SC16 groundwork).

## Decisions

| Topic | Decision | From |
|---|---|---|
| Who records | `therapy.session.record`, and only a therapist of that session | data-scope.md |
| Pre-checks | New list `session_pre_check`; every item in use must be ticked. Values proposed, pending clinical sign-off | Jira step 1 |
| Blood pressure | Always needed to start | Jira step 1 |
| Which therapies use heat | A mark on the therapy (`uses_heat`), set by the admin | Needed by step 1 |
| BP window | Four clinical settings `ward.heat_bp_*`, not set at first: no value is invented. While one is not set, no heat therapy can start | Jira step 1; "not set" is the safe reading, proposed |
| Outside the window | Refused with "ask the doctor". No override: measure again, or skip with a reason | Jira step 1 |
| Start day | Only on the session's own day | Proposed |
| Reasons of Partial and Skipped | Both from `session_skip_reason` | Jira step 2; one list proposed |
| Package | Complete and Partial use the package of the patient's plan, once (AHMS-53) | Jira step 2 |
| Charge | When that package does not cover the session, or there is none: one `THERAPY` charge at the price of the session's day, key `treatment-session-<id>`. Partial is charged in full | Jira step 2 |
| `extra` on the charge | True when the patient holds a package on that day | `ChargeRequest` |
| Paying or not | From the admission of that time, else the visit of that day, else the patient's usual type | Domain rule 12 |
| Offline | Two upload types, `treatment.session-start` and `treatment.session-end`. The computer keeps the therapist's own sessions of today and tomorrow | Jira step 3 |
| Offline start that breaks a rule by the time it is uploaded | Recorded and marked (`rule_missed`), not refused: the treatment was already given. The computer checks the same rules before saving | Proposed |
| Offline record of a session cancelled meanwhile | Refused (`SESSION_CLOSED`); the entry stays on the computer's Sync screen for a person | As walk-ins |

## Steps

1. `V068`: heat mark, session record, pre-checks → verify: `TreatmentSchemaIT`.
2. Start and end, package use, charge → verify: `SessionRecordIT`, one test per rule.
3. Upload and the therapist's list for offline use → verify: `SessionRecordSyncIT`.
4. "My sessions" records, with and without a connection → verify: Vitest, lint, build, browser check.
5. SC3 gets the session record → verify: `npm run test:sc3`, and seen failing once.
6. Docs and `CHANGELOG.md`.
