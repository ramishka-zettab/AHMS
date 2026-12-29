# AHMS-100: walk-in check-in and today's visits (online part)

Offline walk-in is not in this plan: it needs the local store and outbox (AHMS-156, PR #93), offline opening (its
second PR) and AHMS-260. The issue stays In Progress.

## Steps

1. `V029`: optional `opd.visit.complaint` → verify: `WalkInControllerIT` stores it; a blank one is refused.
2. `GET /api/v1/opd/doctors`, `POST /api/v1/opd/walk-ins`, `GET /api/v1/opd/visits/today`, all
   `appointment.manage` → verify: `WalkInControllerIT` (401, 403, validation, happy path).
3. `/walk-in` screen (find or quick-register, type, complaint, doctor, token slip) → verify: `WalkInPage.test.ts`.
4. `/visits` screen (four KPIs, filters, billing state) → verify: `VisitsPage.test.ts`.
5. en/si/ta text, menu, changelog, module doc → verify: lint, tests, build, browser check.

## Decisions

- On duty: an active doctor with an active weekly session today and no leave covering today.
- Waiting: tokens today that are waiting. Estimated wait: patients ahead × `limits.token_slot`. The plan gives no
  formula; the prototype's constants are invented and not used.
- Not yet billed: completed, paying, not billed.
