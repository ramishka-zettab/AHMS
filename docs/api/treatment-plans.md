# Treatment plans API

AHMS-61. Every call needs a **full** `treatment.plan.manage` grant (Doctor and Therapist by default).

| Endpoint under `/api/v1/treatment` | What it does |
|---|---|
| `POST /plans/lookup` `{pid}` | the patient with exactly this number: name, open admission, packages not cancelled, therapies in use, and every plan. 404 when no patient has the number. Audited as `PATIENT_RECORD_VIEWED` |
| `POST /plans` `{pid, requestKey, plan}` | 201 with the plan. The same request again returns the same plan; the key with other content is 409 |
| `PUT /plans/{id}` `{version, plan}` | adds a version. 409 when `version` is no longer the newest; 404 when unknown |

`plan`: `{startDate, entitlementId, lines: [{therapyId, fromDay, toDay, frequency, time}]}`, 1 to 50 lines.

- `startDate` is at most 365 days before or after today (`StartTooFar`); a new version may keep an older one unchanged.
- `fromDay` and `toDay` are 1 to 365, counted from `startDate` (day 1). `time` is `HH:mm`.
- `frequency`: `DAILY`, `ALTERNATE_DAYS` (every second day) or `TWICE_A_WEEK` (the 1st and 4th day of each 7). Each counts
  from the line's first day.
- `entitlementId` is a package of the patient that was not cancelled, or null. A therapy must be in use. A version may keep
  a therapy or package that was retired or cancelled later.
- 400 by field, for example `plan.lines[0].toDay` `DayOrder`.

A plan answers `{id, admissionNo, versions, comparison}`. `versions` is newest first and the first is in force; none is ever
changed or deleted.

**`comparison`** is the version in force against its package: `plannedDays`, `separateDays` and `days` (`date`, `state`).
Therapies on one day are one therapy day, and one therapy day is one package session.

| State | Meaning |
|---|---|
| `USED` | the day used a session of the package |
| `IN_PACKAGE` | a session is left for it, counted in date order from today. The days of the patient's other plans on the same package take sessions too |
| `SEPARATE` | outside the package's days, no session left, or no package: charged separately |
| `NOT_USED` | the day is over and used no session |

It is a forecast. The charge for a day outside the package is sent when the session is completed (AHMS-69).

Audit: `TREATMENT_PLAN_CREATED`, `TREATMENT_PLAN_CHANGED` with ids and the version number.
