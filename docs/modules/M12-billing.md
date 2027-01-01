# M12 · Billing (charge contract)

- **Jira epic:** AHMS-13 (M12 · Billing); the shared core is built in AHMS-154 (M01)
- **Sprint(s):** S1 (charge contract), later sprints for price list, invoices, payments
- **Owner:** M3

## Purpose
Collects what each patient must pay for. Every module that provides something chargeable (consultation, bed, meals,
therapy, medicine, service, package, oil) sends one charge to billing through the contract below, as it is built.
Invoices and payments (AHMS-115 and later) read the charges; they do not create them.

## Screens
None yet. This task is the internal API only.

## API group
Java only, no HTTP endpoint yet. Every charging task links to this page and calls
`com.zettab.ahms.billing.ChargeService`:

- `Optional<Charge> emit(ChargeRequest)`: send a charge. Empty means "no charge" (non-paying patient).
- `Optional<Charge> emitMedicine(ChargeRequest)`: the same for a medicine, whose price stays on the medicine catalogue
  (AHMS-86): `priceItemId` is the pharmacy item, `qty` is in its dispensing unit and the price is its selling price now.
  So `price_item_id` of a charge from source module `pharmacy` is an item id, not a price-list id.
- `Charge reverse(long chargeId, String reason, String userId)`: cancel a charge that is not invoiced yet.

When an HTTP endpoint wraps either method it must check a permission server-side (`ahms-domain-rules` 7 and 14);
reversing needs its own permission key.

### `emit` rules
1. **Idempotent.** `idempotencyKey` is unique across all charges. The same key from the same source with the same
   content (patient, kind, price item, quantity) returns the charge that already exists, so a retry or double click
   never bills twice. Pick a key that is the same on every retry, e.g. the dispense id. Keys starting with
   `reversal-of-` are reserved for reversal rows and refused.
2. **Source-linked.** `(sourceModule, sourceId)` says where the charge came from. The same key under a different
   source, or with different content, throws `ChargeConflictException` (HTTP 409); no second charge is made. The
   database enforces it with `UNIQUE (source_module, source_id, idempotency_key)` and `UNIQUE (idempotency_key)`.
3. **Price is looked up, never sent.** The unit price is read through `PriceLookup` for `priceItemId` on
   `serviceDate` (effective-dated). No price in effect gives `InvalidInputException` (400) and stores nothing.
   `amount = qty × unit price` and must be a whole number of cents: a quantity that would make part of a cent is
   refused, never rounded (rounding policy is a finance decision, see Open decisions).
4. **Non-paying.** The caller passes the `payerType` recorded on the visit or admission. For `NON_PAYING`,
   `NonPayingChargePolicy.isChargeable(kind)` decides; by default nothing is charged and `emit` returns empty with no
   row (Q10, Q28). An admin turns a kind on under "Settings used".
5. Joins the caller's transaction: the charge commits or rolls back with the action that caused it.

### `reverse` rules
- Adds a new row with the opposite amount, `reverses_charge_id` pointing at the original and the reason, and marks
  the original `REVERSED`. Nothing is deleted or has its amount changed.
- Only an `UNBILLED` charge can be reversed. An `INVOICED` charge is corrected with a credit note (AHMS-115): `reverse`
  throws `ChargeConflictException`. A reversal cannot be reversed. Reversing twice returns the same reversal.
- Writes a `CHARGE_REVERSED` audit row (references only, no reason text).

## Entities
`billing.charge` (migration `V005__billing_charge.sql`): id, patient_id, visit_id, admission_id, payer_type,
source_module, source_id, idempotency_key, kind (CONSULTATION, BED, MEALS, THERAPY, PHARMACY, SERVICE, PACKAGE, OIL),
description, qty, unit_price, amount (`numeric`), price_item_id, extra, status (UNBILLED, INVOICED, REVERSED),
invoice_id, reverses_charge_id, reversal_reason, created_by, created_at. See [database.md](../database.md).

Patient, visit, admission, price item and invoice ids have no foreign keys yet; those tables arrive with their modules.

## Rules
- **Append-only.** Triggers block DELETE and TRUNCATE (they also stop a superuser) and the owner's rights are revoked.
  UPDATE may change only `status` and `invoice_id`, and only UNBILLED → INVOICED (with an invoice id, set by
  invoicing) or UNBILLED → REVERSED. Amount, price, source and key never change.
- **Money is `numeric(14,2)`**, `Money` in code; the currency is not stored on the row (LKR today, a setting).

## Settings used
`money.non_paying_charges_<kind>` (`YES` or `NO`, unset at first), for `bed`, `meals`, `therapy`, `pharmacy`
(medicines), `service`, `package` and `oil`. `YES` makes `emit` charge a non-paying patient for that kind; `NO` or
unset sends no charge. There is no setting for consultation: Q10 says it is free and OPD sends no charge for it.
A change applies to charges sent afterwards, not to earlier ones. No setting covers a doctor's fee: billing has no
kind of its own for it, so a module that sends one as `SERVICE` follows the `service` setting.

Prices come through one port:
- `PriceLookup`: the [price list](../api/price-list.md) (AHMS-86), in `billing.price`. An item with no price on the
  date is refused.

## Offline mode
Not decided yet; the sync design (AHMS-98). The idempotency key is what lets an offline retry be safe.

## Charges emitted
None from billing itself. Each charging module lists its own and links here.

## Permissions
None yet (no endpoint). See the `emit` and `reverse` notes above.

## Open decisions
- Q10 and Q28 are "Standard default, not approved by the hospital yet": non-paying patients are charged for nothing
  unless an admin setting says otherwise. Revisit when the hospital approves.
- Rounding of quantity × price when it is not a whole number of cents (finance).
- Whether a charge must always have a visit or an admission: both are optional today (walk-in sales).
