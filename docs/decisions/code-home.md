# Decision: code home for AHMS

- **Status:** Accepted
- **Jira:** AHMS-18
- **Date:** 2026-12-17
- **Approver:** Ramishka Madhushan
- **To be folded into:** ADR-0001 (AHMS-22)

## Context
The plan (conflict C3) said the Phase 0 skeleton sits, uncommitted, in `C:\Work\ZettaB\AHMS`, while this repository held only process files. One code home is needed before any other work.

## Inventory (checked 2026-12-17)
- `C:\Work\ZettaB\AHMS` does not exist on the development machine, so there is nothing to compare or import.
- This repository has empty `backend/` and `frontend/` folders and the process files (CLAUDE.md, skills, docs templates).
- No research notes (IPD report, 5 notes) were found, so `docs/research/` is not created.

## Decision
The single code home is this GitHub repository (`ramishka-zettab/AHMS`), because the branch rulesets, CHANGELOG and skills already live here. `backend/` and `frontend/` start fresh in AHMS-77 and AHMS-83.

## Consequences
- No skeleton, build output or secrets were imported.
- If the old folder turns up, it is not deleted; anything useful is imported by a new task.
- ADR-0001 (AHMS-22) must record this decision.
