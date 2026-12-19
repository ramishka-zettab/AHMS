# AHMS-56: Duplicate detection and review queue (plan)

Jira: https://zettabv2.atlassian.net/browse/AHMS-56 · Branch: `feature/AHMS-56-duplicate-detection-review-queue`

## Goal

SC2, "Detect a possible duplicate and route it for review." Likely duplicates are **flagged, never merged automatically**
(PLAN Rules; domain rule 2). A reviewer with `duplicate.review` decides. In R1 a confirmed duplicate only **links** the two
records and names the primary PID. No patient data is changed or merged (a full merge is R2, AHMS-78).

## Decisions taken in this run (autonomous mode)

1. **Scoring weights live in the database, not in code.** The settings module (AHMS-144) is not built yet, so this PR adds
   `patient.duplicate_rule` (`rule_key`, `value`), read at runtime. The repeatable seed holds the defaults the Jira
   issue gives: `SAME_NAME` 55, `SIMILAR_NAME` 30, `SAME_DOB` 30, `SAME_PHONE` 40, `SAME_NIC` 70, `FLAG_THRESHOLD` 30,
   plus `SIMILAR_NAME_MAX_EDITS` 2 (how close two names must be to count as "similar"). The seed is insert-only
   (`ON CONFLICT DO NOTHING`), so an admin's change is never overwritten. The admin screen for these values belongs to
   AHMS-144; a follow-up Jira issue records it.
2. **Name matching.** Names are normalised: first + last name, lower case, any run of characters that are not letters
   or digits becomes one space, trimmed. Equal normalised names score SAME_NAME. Otherwise, a Levenshtein distance of
   `SIMILAR_NAME_MAX_EDITS` or less scores SIMILAR_NAME. The two never add up. Phone is `patient_contact.mobile`, and NIC
   is compared case-insensitively. An empty NIC or phone never matches.
3. **Candidates.** SQL picks other patients that share the DOB, mobile or NIC, or the normalised first or last name. Java
   then scores them. Pairs at or above the threshold get a flag. Each unordered pair gets one flag (unique on
   `least/greatest`), and running the check again does not create a second flag.
4. **Hook.** `DuplicateCheckService.checkPatient(patientId)` is the public entry point. Registration (AHMS-49) and
   offline upload remapping (AHMS-25) call it when they are built. Neither exists on `dev` yet, so this PR tests the
   service directly.
5. **Decisions.** A flag is `OPEN`, `NOT_DUPLICATE` (a reason is required, 4 to 500 characters) or `CONFIRMED` (the
   primary patient must be one of the pair). "Undo" puts a decided flag back to `OPEN` and clears the decision. Every
   decision and undo writes an audit row in the same transaction, with references only (flag id, patient ids), no
   names. Flag creation is audited as `DUPLICATE_FLAGGED`. Flag rows are never deleted (delete trigger, like the
   patient tables).
6. **Permission.** `duplicate.review` already exists and the ADMIN role holds it by default. The role grants stay
   unchanged.

## Steps

1. **Migration** `V012__patient_duplicate.sql`:
   - `patient.duplicate_rule (rule_key PK, value int >= 0)`.
   - `patient.duplicate_flag (id identity, patient_id, candidate_patient_id FKs, score, reasons text[], status CHECK,
     decision_reason, primary_patient_id, decided_by, decided_at, created_at)`.
   - Checks: patient ≠ candidate; primary is one of the pair when CONFIRMED; reason present when NOT_DUPLICATE; decision
     fields null when OPEN.
   - A unique index on the unordered pair, and a no-delete trigger.
   - Seed in `R__patient_duplicate_rule.sql`.
   - **Verify:** a schema IT proves each constraint (pair unique, self-pair refused, delete refused, CONFIRMED without
     primary refused).
2. **Scoring (pure Java)** with `DuplicateScorer` and `NameNormaliser`. **Verify:** unit tests for each rule, no double
   count of same and similar name, empty NIC or phone, threshold boundary (29 not flagged, 30 flagged), and weights
   taken from the passed-in rules (not constants).
3. **`DuplicateCheckService.checkPatient`** creates flags. **Verify:** IT: two patients with the same name and DOB give
   one OPEN flag with score 85 and reasons; a re-run adds none; an unrelated patient gets none; changing a rule in the
   DB changes the result; an audit row `DUPLICATE_FLAGGED` exists.
4. **Review API** under `/api/v1/patients/duplicates`, guarded by `hasPermission(null, 'duplicate.review')`:
   - `GET` lists flags (status filter, default OPEN, paged), with both patients' PID and names for the list.
   - `GET /{id}` returns the side-by-side compare (PID, names, DOB, sex, mobile, NIC, city, status) and the reasons.
   - `POST /{id}/not-duplicate {reason}`, `POST /{id}/confirm {primaryPatientId}` and `POST /{id}/undo`.
   - **Verify:** ITs: each action and its audit row; 403 without the permission; 409 when deciding a flag that is not
     OPEN or undoing an OPEN one; 400 for a short reason or a primary outside the pair; 404 for an unknown id. No
     endpoint changes or merges patient rows (patient row and PIDs unchanged after confirm).
5. **Frontend** `modules/duplicates`: list, compare panel, the three actions with reason and primary inputs. Route
   `/patients/duplicates` with `meta.permission = 'duplicate.review'`, a menu entry, and EN/SI/TA locale keys.
   **Verify:** vitest UI tests: the list renders, compare shows both records, "Not the same person" needs a reason,
   confirm sends the chosen primary, undo works, and the menu shows only with the permission. Also `npm run lint`,
   `npm test`, `npm run build`.
6. **Docs:** `CHANGELOG.md` entry; `docs/database.md` (tables, ER, rule 7 no longer "planned").
   **Verify:** read the diff.
7. **Full check:** `cd backend && ./mvnw -B verify` (integration tests must run, not be skipped), plus the frontend
   lint, test and build.

## Out of scope

- The settings admin screen for the weights (AHMS-144).
- Calling the hook from registration or offline upload (AHMS-49, AHMS-25).
- Any data merge (AHMS-78).

## What changed from the plan

- **Decision 3 (candidates).** The SQL candidate search matched first or last name by exact equality, which was narrower
  than the scorer (a typo in both name parts, or punctuation differences, never became a candidate). SQL now finds
  candidates by DOB, mobile and NIC only. A name pass in Java streams every other patient's name once per check and keeps
  those whose normalised full name equals the subject's or is within `SIMILAR_NAME_MAX_EDITS`, with the scorer's own
  normalisation and distance. The profiles of the union of ids are then loaded and scored. No new dependency or Postgres
  extension.
- **Indexes.** The two `lower(btrim(first_name))` and `lower(btrim(last_name))` indexes in V012 became unused and were
  removed (V012 is not merged yet).
