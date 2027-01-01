# AHMS-121 Dispensing: plan for what is left

Done: allergy match and label PDF (PR #144). **Starts when AHMS-116 is on `dev`**; written from its branch at `2bba1ba`,
so check names again first. Built on the unapproved defaults for Q12 and Q13 (the issue says to wait; the user said go
ahead).

## Choices

- **Short stock:** a line without enough usable stock is not dispensed; the others are, and the prescription stays
  `PART_DISPENSED` with those lines waiting. No "owed quantity" is kept (the issue allows either; this is less to keep).
- **One transaction:** lock the prescription `FOR UPDATE` and require `CHECKED` or `PART_DISPENSED`; re-run the allergy
  match on the server; one `StockService.post` for all lines; one `ChargeService.emit` per line (key
  `dispense-<dispensingId>-<lineNo>`, payer type from the visit); set the status. Any failure rolls back all of it.
- **Allergy:** a match needs `checkedWithPrescriber: true`, stored with who and when. No recorded allergies and
  "not recorded" are shown differently.
- **Send back:** status `SENT_BACK` with a reason code from a new reference list, seeded as pending sign-off.
- **Permission:** full `pharmacy.dispense`, the counter only.

## Slices (one PR each, test first)

| # | Content | Check |
|---|---|---|
| 1 | `V050+`: `pharmacy.dispensing`, `dispensing_line` (lot, qty), new statuses in `prescription_protect`, send-back reason list; `PrescriptionService` methods to lock and change status | migration ITs: a status change outside the allowed ones is refused |
| 2 | Dispense and send-back endpoints | ITs: earliest batch; expired never used; charge failure leaves stock unchanged; retry moves and charges once; allergy not confirmed is refused; short line left waiting; 401/403 and audit |
| 3 | Queue and detail screens with patient banner, allergies, batch suggestion, offline warning (`useOnline`), three languages | component tests; browser check |
| 4 | Label preview and print from the dispensing | IT on the PDF endpoint; print preview |
| 5 | Offline: counter stock and queue on the computer, change type `pharmacy.dispense`, shortfall as a `STOCK` conflict with its handler | offline harness: nothing lost or doubled; two computers, last units |

SC7 and SC8 as acceptance tests close slice 3.

## Blockers and open points

- **No price list (AHMS-86).** Nothing implements `PriceLookup`, so every charge for a paying patient is refused and,
  because of the one transaction, so is the dispensing. Slice 2 can be tested with a test price bean, but paying
  patients cannot be dispensed to until AHMS-86 exists.
- **Offline entry without a visit.** AHMS-116 refuses an offline prescription whose visit is not on the server; a
  dispensing made from it offline would then have nothing to attach to. Settle in slice 5: hold it as a conflict.
- The label stock size is a setting to add in slice 4; the value comes from the hospital.
- Prototype v10 could not be opened, so screen layout follows the plan and existing screens.

## What changed from the plan

- Slice 1: send back is allowed only while nothing is dispensed, and a sent-back prescription can still be marked
  entered in error, which frees its paper number for the corrected entry. The queue and today's paper numbers already
  allow for the new statuses.
- Slice 1 is two migrations (`V063` pharmacy, `V064` clinical), numbered after the migrations that merged first. A prescription line keeps its unit factor from
  the time it was saved. The database refuses more than was prescribed, and send
  back or entered in error once a dispensing exists.
- For slice 2: look up the entry key before inserting (the trigger refuses a retry on a `DISPENSED` prescription before
  the unique key does), and require a full `pharmacy.dispense` grant for dispense and send back.
- For slice 3: `ReadyList.vue` offers "entered in error" on every queued row; the queue needs the status so it is not
  offered on a part-dispensed one.
- For slice 2: patient history (AHMS-116) labels only "entered in error"; it must label a sent-back prescription
  before anything can send one back.
- Slice 2: the price list holds no medicines (AHMS-86), so billing got `emitMedicine`, priced from the catalogue. The
  server picks the batches; the pharmacist does not choose them. The tests for it are in `prescription.DispensingIT`.
- For slice 3: the screen needs a read of the suggested batches and allergy matches before dispensing; there is none yet.
- Open: a charge that is not whole cents is refused, and with it the dispensing, until finance decides rounding (M12,
  open decisions).
