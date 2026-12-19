# AHMS-154 Charge contract: plan

Source: Jira AHMS-154, ahms-domain-rules 6, 7, 12, 13; Q10 and Q28 (standard defaults).

**Decisions made because the dependencies do not exist yet** (no price list, settings, patient or invoice tables):
- Price list and settings are ports (`PriceLookup`, `NonPayingChargePolicy`) with placeholders that refuse to guess
  (no prices; non-paying charged nothing). AHMS-86 and AHMS-144 supply the real beans.
- Patient, visit, admission, price item and invoice ids are plain `bigint` columns, no foreign keys yet.
- The caller passes `payerType` from the visit or admission, because that record does not exist yet.
- The Jira column list has status `REVERSED` and `invoice_id`, so the row needs two guarded UPDATEs; a trigger
  allows only UNBILLED → INVOICED/REVERSED on those two columns and nothing else (rule 7).
- A key reused under another source is rejected, so there is also `UNIQUE (idempotency_key)` next to the tuple key.

Steps (each verified by a test in `ChargeTableIT` or `ChargeServiceIT`):
1. Migration V005 with unique constraints, amount check, append-only trigger → verify: ChargeTableIT.
2. `ChargeService.emit`: idempotent, conflict, price by date, non-paying → verify: ChargeServiceIT (incl. concurrency).
3. `ChargeService.reverse`: reversal row, never deletes → verify: ChargeServiceIT.
4. `docs/modules/M12-billing.md` and CHANGELOG.
