# AHMS-61 · Treatment plans

Jira: https://zettabv2.atlassian.net/browse/AHMS-61. Builds on AHMS-48 (`V056`) and AHMS-53 (`V065`).

**Done when:** plans can be entered and compared with the package.

## Decisions

| Topic | Decision | From |
|---|---|---|
| Who enters | New key `treatment.plan.manage`, full for Doctor and Therapist. The same key will book sessions (AHMS-65) | User, 2027-01-01 |
| One package session = one therapy day | Therapies on the same day use one package session together | Jira; user, 2027-01-01 |
| Versions | A change adds a version (start date, package, lines); earlier ones are never changed or deleted | Jira step 1 |
| Package of a plan | Picked from the patient's packages, or none. AHMS-69 uses the sessions of that one | Proposed |
| Admission | The patient's open admission, if there is one, is added when the plan is made | Proposed |
| Twice a week | The 1st and 4th day of each 7 days, counted from the line's first day. The issue does not say which days | Proposed |
| Charged separately | A planned day outside the package's valid days, or after its last free session in date order. It is a forecast: the charge is sent when the session is completed (AHMS-69) | Jira step 3 |
| A past planned day that used no session | Shown as not used; it takes nothing from the package | Proposed |
| Finding the patient | By exact patient number, audited, as for a sale; no name search | AHMS-116 pattern |

## Steps

1. `V066`: plan versions, append-only; the package of a version belongs to the same patient → verify: `TreatmentSchemaIT`.
2. `PlanComparison` and `PlanFrequency` → verify: `PlanComparisonTest`.
3. Key `treatment.plan.manage` and `/api/v1/treatment/plans` (lookup, create, change) → verify: `TreatmentPlanIT`, `IdentitySchemaIT`.
4. Screen `/treatment-plans` in three languages → verify: Vitest, lint, build, browser check.
5. Docs and `CHANGELOG.md`.
