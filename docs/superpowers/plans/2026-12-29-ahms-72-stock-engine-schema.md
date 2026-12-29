# AHMS-72 Stock engine schema

Source: AHMS-72 (Jira); Q12 standard default (not yet approved by the hospital).

## Choices

- One engine and one ledger for `PH`, `S1` and `S2`, in the `pharmacy` schema (no new schema). `stores` and `mfg` use it
  through a service, never the tables.
- `bigint` keys as built (AHMS-242 is open). Locations and units are referenced by code.
- `stock_balance` changes only through the ledger insert trigger, so `on_hand` equals the sum of the ledger per lot.
  The balance row is created with the lot and updated, never upserted (the `CHECK` would refuse a negative proposed row).
- Expired is derived from `expiry_date`, not a lot state.
- `medicine_form` is a new, empty reference list; the hospital supplies the forms.
- No FK from the `core` store-scope tables to `stock_location`, and no Java beyond the test.

## Steps

1. `StockSchemaIT`, one test per rule → verify: fails because the tables do not exist.
2. `V024__pharmacy_stock_engine.sql`, `R__pharmacy_stock_location.sql`, `R__pharmacy_unit.sql`, `medicine_form` list
   → verify: `StockSchemaIT` passes.
3. `docs/database.md`, `docs/reference-data.md`, `CHANGELOG.md` → verify: read through.
4. `./mvnw verify`, security review, review rounds, PR into `dev`.

Migration number: `V024`, because AHMS-28 merged first with `V023`.

## Left to later tasks

- AHMS-75: FEFO, expired and non-`AVAILABLE` lots refused, lock order, more than 3 decimals refused, retries, average
  cost, offline shortfall.
- AHMS-105: drawn lot belongs to the sending location, paired ledger entries, variance record, transfer numbers.
- AHMS-109: reason and tolerance checks, blind count.
- A unit added on the reference-data screen is registered in `pharmacy.unit` only at the next start; registering it at
  once is AHMS-80.
