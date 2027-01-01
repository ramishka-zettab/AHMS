# M06 · Prescriptions

- **Jira epic:** not recorded here
- **Built so far:** AHMS-116 entry and check (backend and screen), dispense queue, entered in error, offline entry and upload, photo of the paper, patient history

## Purpose
The doctor writes on a paper pad. The pharmacist types it as written and checks it against the paper, so that it can be
dispensed (AHMS-121). The system records; it never suggests a medicine or a dose.

## Screens
`/pharmacy/prescriptions` (menu **Prescriptions**, `prescription.enter`).

- The patient is one of today's visits, or found by the exact PID; then the prescribing doctor, the paper number or
  "no printed number", and the medicine lines. The check box clears when a line is changed, added or removed. Saving
  also needs `prescription.verify`.
- After saving it shows the RX number, and asks to write it on a paper that has none. A photo of the paper can be added
  there or from the ready list; saving never waits for it.
- The doctor sees prescriptions in the patient's history (`/patients/{id}/history`).
- **Ready to dispense** (with `pharmacy.dispense`) lists what is waiting; "Entered in error" (with
  `prescription.verify`) takes a reason.

## API group
`/api/v1/prescriptions`, see [prescriptions](../api/prescriptions.md).

## Entities
`clinical.prescription` and `clinical.prescription_line` (`V051`), `clinical.prescription_photo` (`V062`),
`pharmacy.dispensing` and `dispensing_line` (`V063`), statuses in `V064`, see [database](../database.md). Number type `RX`.

## Rules
- A prescription is saved already checked; an unchecked one cannot exist.
- Lines are written with their prescription and never changed, added or removed.
- A saved prescription is never edited or deleted; only its status moves. `CHECKED` goes to `PART_DISPENSED`,
  `DISPENSED`, `SENT_BACK` or `ENTERED_IN_ERROR`; `PART_DISPENSED` to `DISPENSED`; `SENT_BACK` to `ENTERED_IN_ERROR`,
  which frees its paper number. The counter dispenses and sends back
  through the API; its screens are the next part of AHMS-121.
- One paper number, one prescription.
- A patient is found from today's visits or by the exact PID; there is no name search
  ([data scope](../security/data-scope.md)).

## Settings used
Reference lists `medicine_frequency`, `medicine_when` and `prescription_send_back_reason` (proposed values), number format `RX`.

## Offline mode
Entry works offline and uploads later (`pharmacy.prescription`), with the temporary number `RX-<device>-0001`. The
computer offers what was last pulled: today's visits and paper numbers only on the day they are of. A typed PID that is
not among them is checked by the server on upload. The dispense queue, entered in error and the photo need the server.

## Charges emitted
Dispensing sends one `PHARMACY` charge a line (source `pharmacy`, source id the dispensing) for a paying visit (and for a
non-paying one only when `money.non_paying_charges_pharmacy` says so), priced from the catalogue's selling price.

## Permissions
`prescription.enter` and `prescription.verify` to save, `pharmacy.dispense` for the queue and a prescription,
`prescription.verify` for entered in error. All need a full grant.

## Open decisions
Q13 (typing and checking), Q14 (paper pads) and C6: standard defaults, not yet approved by the hospital.
