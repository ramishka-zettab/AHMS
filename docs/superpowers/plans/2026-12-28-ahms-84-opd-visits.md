# AHMS-84: OPD schema, visit service and consultation charge

**Goal:** visits work with a per-visit paying or non-paying type, and a paying visit creates exactly one consultation charge.

**Decided with the project owner (2026-12-28):**
- A visit is a follow-up when the patient completed an earlier visit (any doctor) within N days. N is a setting that starts unset.
- Visit number `V-{YYYY}-{NNNNNN}`, restarting each year.
- The price list (AHMS-86) is not built: completing a paying visit is refused until a price exists.

**Scope:** database and Java service only. No endpoint and no screen: check-in (AHMS-96), walk-in (AHMS-100) and the queue (AHMS-89) call the service and add the permission checks.

**Domain rules touched:** 1 (no invented values), 6 (idempotent charge), 12 (paying per visit), 13 (settings).

**Non-paying:** the charge contract creates no billing row for a non-paying patient, so the "recorded with zero" of the issue is `opd.visit.consultation_amount = 0.00`.

## Steps

1. Migration test for `opd` tables, constraints and guard trigger → verify: fails, then passes with `V017__opd_visits.sql`.
2. Seeds: number type `VISIT`; settings for the two price items and the follow-up window → verify: seed tests.
3. `VisitService` (walk-in, check-in, change type, complete) with audit → verify: `VisitServiceIT` fails, then passes.
4. Docs and changelog → verify: `./mvnw verify`, frontend unchanged.
