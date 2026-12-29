# AHMS-100: offline walk-in, server upload

Follows [the online part](2026-12-29-ahms-100-walkin-checkin.md). Owner decisions, 2026-12-30: offline tokens are
`W-REC1-001` per computer; part 1 of AHMS-260 is enough to merge offline walk-in into `dev` (recovery is AHMS-273,
required before the device API is switched on).

## Steps

1. `opd.walk-in` upload handler, needing `appointment.manage` → verify: `WalkInSyncIT`.
2. Visit and token take the event's day, time and token number → verify: a walk-in from yesterday keeps yesterday.
3. Every refusal is final, never a server error → verify: open visit, unknown patient, reused token and bad input are
   refused and the next change still applies.

No migration.

## Still to do

- Send doctors, today's sessions and leave dates, and the registration rules to computers.
- Walk-in screen offline: local search, quick registration with a temporary number, device token and slip.
