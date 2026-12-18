# AHMS-66: Hospital questions register (Q1–Q48)

Jira: AHMS-66 (depends on AHMS-36, done). Source: [PLAN] "Questions for the hospital" section
(the `QS` and `ANS` data in the plan artifact), plus the Jira `needs-Q<n>` labels for the
question → task mapping.

## Design (decided in autonomous mode, 2026-12-18)

- One file: `docs/hospital/hospital-questions.md`, one table with 48 rows, in the plan's order (Q1 = first row).
- Columns: `#`, Module, Question, Who answers, Needed before, Status, Answer, Approved by · date,
  Decision issue, Unblocks tasks.
- Status uses the plan's four values: **Answered** (`A`), **Partly answered** (`P`),
  **Standard default** (`D`), **Open** (no entry). Current plan data: 12 answered, 5 partly answered,
  31 standard defaults, 0 open.
- Answer text is copied from the plan's current `ANS` data, not the older `ANS0`.
- Approver names are not recorded in any source, so none are invented:
  - Answered: `Hospital, 2026-12-16 (name to record)`; Q1 is `Hospital, 2026-12-15 (name to record)`.
  - Partly answered and standard default: `Not approved yet`.
- "Unblocks tasks": the plan's §9.2 is not in the artifact. The same mapping lives in Jira as
  `needs-Q<n>` labels on each task (imported from the plan), so it is taken from there. Keys of
  backlog (R2/R3) tasks are marked "(R2)" / "(R3)".
- "Decision issue": the Jira issue with label `Q<n>` in the Questions & decisions epic (AHMS-158).
  Every partly answered or default question already has one (created by the plan import,
  AHMS-106); answered questions show `—`.
- A "How to record an answer" section: record the answer, the approver's name and role, and
  the date in this file and on the Decision issue, then close the issue. A standard default on a
  clinical matter (who answers names the medical director, a physician, the Panchakarma lead,
  clinical governance or medical staff) needs a doctor's approval before it is used.
- A short "Related conflicts" note: Q8 ↔ C4 (AHMS-217), Q15 ↔ C11 (AHMS-172), Q16 ↔ C10 (AHMS-170).

## Steps

1. Write the table → verify: 48 data rows; status counts are 12 / 5 / 31 / 0 and match the plan data.
2. Fill "Unblocks tasks" → verify: every row names at least one task.
3. Write the process and conflicts sections → verify: the clinical-approval rule is stated.
4. Decision issues → verify (Jira search `labels = hospital-question`): every P/D question has one.
5. `docs/README.md`: move `hospital/hospital-questions.md` from "still to be written" into the
   folders table as a link → verify: no AHMS-66 row is left in "still to be written".
6. `CHANGELOG.md` entry under Added → verify: present, with the key and plan link.

No code changes, so there are no unit tests. The checks are the counts above (run with `grep`).

## What changed from the plan

- Answered questions Q26, Q27, Q31 and Q32 do have Decision issues ("Provide real values":
  AHMS-220, AHMS-221, AHMS-159, AHMS-163), so the register links them instead of showing `—`.
  The status definitions say why.
- The `hospital/` folder row in `docs/README.md` was reworded so it does not repeat the new file row.
