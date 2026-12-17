---
name: ahms-domain-rules
description: Use when a change touches patients, clinical notes, prescriptions, stock or batches, charges, invoices, payments, advances, refunds, packages, beds, admissions, or any price, tax rate, limit or threshold in the AHMS hospital system
---

# AHMS domain rules

These rules are non-negotiable. Each needs an enforcement point (a database constraint, a transaction, or a server-side check where a constraint cannot express it), application logic and an automated test. If a request conflicts with one, stop and say so; do not work around it, even under time pressure ("just for today", "don't overthink it").

Sources: the AHMS system plan ([PLAN], https://claude.ai/artifact/47qhrAZr3YZWpood5CkrGo, sections named below), `CLAUDE.md` (No hard-coding, Security). If the [PLAN] link cannot be opened, this table and `CLAUDE.md` are the rules to follow; ask before relaxing any of them.

## The rules

| # | Rule | Means in code | Enforced by | [PLAN] |
|---|------|---------------|-------------|--------|
| 1 | **The system records; clinicians decide** | Never diagnose, prescribe, or invent a clinical threshold, tax rate or charging policy. Seed values are labelled "pending clinical sign-off" | a test that clinical fields are written only from user-supplied request fields, and that every seeded default is a settings row flagged pending sign-off | Rules, Overview |
| 2 | **One permanent patient ID; no auto-merge** | Likely duplicates are flagged for human review, never merged automatically. The ID never changes or gets reused | unique patient-ID constraint, no merge code path without a human review step (AHMS-46, AHMS-56) | Rules, OPD |
| 3 | **Clinical notes only move forward** | Draft → Finalised → Amended (addendum with reason, both versions kept) → Entered in error (soft void). Never overwrite or delete | state-transition check in the service, plus no `UPDATE` of finalised content and no `DELETE` (consultation and ward modules) | Rules |
| 4 | **Stock changes only through the ledger** | No `UPDATE stock SET qty`. Every movement is an append-only ledger row against a batch with an expiry date; corrections are reversing entries | AHMS-72, AHMS-75 | Pharmacy |
| 5 | **FEFO; expired batches are blocked** | Dispense from the earliest-expiring valid batch. An expired batch cannot be picked, even by override. Dispensing and the stock movement are one transaction | AHMS-75, AHMS-121 | Pharmacy |
| 6 | **Charges are idempotent and source-linked** | Every charge carries `(source_module, source_id, idempotency_key)`, unique. A retry or double click returns the existing charge. The same key with a different source is rejected with a conflict, never a second charge | unique constraint on that tuple and a conflict check in `ChargeService.emit` (AHMS-154) | Money |
| 7 | **Nothing financial is edited or deleted** | Finalised invoices and payments are immutable. Corrections are reversals, refunds or credit notes: new append-only rows linked to the original, never a status or amount changed on the existing row, each with its own permission | AHMS-115, AHMS-135 | Money |
| 8 | **Advances are not revenue** | An advance is money held until allocated to an invoice. Do not book it as income on receipt | AHMS-122 | Money |
| 9 | **A package session is consumed once** | Completing a session reduces the entitlement and creates no new revenue. Duplicate consumption is blocked | AHMS-53, AHMS-69 | Money |
| 10 | **One active bed allocation per bed** | A database constraint plus a transaction, tested under concurrency. A bed is released only by discharge or a recorded transfer, in the same transaction as the new allocation | AHMS-73, AHMS-91 | IPD |
| 11 | **Allergy gate before inpatient orders** | Orders stay blocked until allergy status is recorded | AHMS-82, AHMS-103 (server-side check in the order service, not only the UI) | IPD |
| 12 | **Paying or non-paying, per visit and admission** | Recorded on the visit/admission. Everything given is recorded the same way; only charging differs. Bed offers follow the kind of ward | required paying/non-paying field on the visit and admission, checked when offering beds (AHMS-84, AHMS-82) | OPD, IPD |
| 13 | **Settings, not hard-coded values** | Prices, tax rates, limits, round times and number formats live in the database (settings module) and are read at runtime. Money is `numeric`, never float; the currency (LKR today) is a setting, not a literal | AHMS-144 | Money, `CLAUDE.md` |
| 14 | **Data scope is checked on the server** | Every screen, search, report and print is filtered by the user's role and store access. The UI hiding something is not enough | server-side scope filter in every query and endpoint, plus a negative scope test (see `ahms-backend-module`, planned in AHMS-55) | Access |

## Before you write code

1. Name which rules the change touches (use the numbers above).
2. For each, find the enforcement point named in the table (constraint, transaction or server-side check). If none exists yet, add it in the same change.
3. Add a test that tries to break the rule (second charge with the same key, expired batch, second bed allocation) and watch it fail first.

## Common rationalizations

| Excuse | Reality |
|--------|---------|
| "It's only 5% / one small value, hard-code it for now" | Rates are configuration set by finance. A constant in code needs a deploy to change and cannot differ by date |
| "Just fix the stock number, it's wrong" | Post an adjustment through the ledger with a reason. The history is the record |
| "Edit the invoice, the customer is waiting" | Reverse and re-issue (credit note). Never edit a finalised invoice |
| "Retry will be fine, charging twice is unlikely" | Retries are normal, especially offline. Idempotency key or it is a bug |
| "The doctor will catch it, skip the allergy check" | The gate exists because orders run in busy wards. Keep it |
| "Merge the duplicate patient automatically, it's obviously the same" | Flag only. A human reviews |
| "The manager said do it today" | Urgency does not change a domain rule. Propose the compliant way, then ask what is unclear (for example which items the tax applies to) |

## Red flags: stop

- A literal tax rate, price, limit or threshold in code or a migration seed that is not in a settings table
- `UPDATE` or `DELETE` on a ledger, charge, invoice, payment or audit table
- Stock quantity written as a plain column value
- A charge created without an idempotency key
- A query that returns patient data without a scope filter
- Float or double for money

## Related

`CLAUDE.md` (No hard-coding, Security, Quality flow) · `SKILLS.md` (index of project skills)
