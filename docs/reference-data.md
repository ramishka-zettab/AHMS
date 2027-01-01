# Reference data (lookup lists)

Dropdown lists live in the database (`core.ref_list`, `core.ref_item`), not in code. Added in AHMS-152.

## Rules
- A **list** is created by a migration when a form needs one. An **item** is added, renamed, reordered or deactivated by an admin (permission `settings.edit`, screen **Reference data** in the side menu).
- An item **code** is permanent (`A-Z`, `0-9`, `_`). Other tables store the code, so the database refuses to change or delete a code. To stop using an item, deactivate it.
- Labels: English is required. Sinhala and Tamil may be empty until the hospital's language reviewer supplies them (Q7); readers show the English label then.
- Status lifecycles (appointment, admission, invoice and so on) are **not** reference data: they are state machines in code, and an admin editing them could break rules.
- The seed (`R__core_reference_data.sql`) only adds missing lists and items. It never overwrites an admin's change.

## API
| Endpoint | Who | What |
|---|---|---|
| `GET /api/v1/reference-data` | any signed-in user | every list, active items only, with `version`; `ETag` and `If-None-Match` give `304` when unchanged (this is what the offline pull should store) |
| `GET /api/v1/reference-data/{key}` | any signed-in user | one list, active items only |
| `GET /api/v1/admin/reference-data[/{key}]` | `settings.edit` | the same with deactivated items |
| `POST /api/v1/admin/reference-data/{key}/items` | `settings.edit` | add `{code, labels{en,si,ta}, sortOrder?}` (`409` if the code exists) |
| `PUT /api/v1/admin/reference-data/{key}/items/{code}` | `settings.edit` | change `{labels, sortOrder, active}` |

There is no delete. Every admin change writes an audit row (`REFERENCE_ITEM_ADDED`, `REFERENCE_ITEM_CHANGED`). The server keeps the lists in memory and reloads them after a change.

## Using a list in a form (frontend)
```ts
const { options } = useReferenceList('title')   // frontend/src/modules/reference-data/useReferenceList.ts
// <v-select :items="options" ...>  options = [{ value: 'MR', title: 'Mr' }] in the current language
```

## Seeded lists
Every value below is a **proposal** from the system plan or a typical value; none is copied from the prototype demo data. The hospital confirms final values (see `automation/needs-human.md`).

| List key | Name | Source | Codes |
|---|---|---|---|
| `title` | Titles | Registration form (proposed; not in plan) | MR, MRS, MISS, MS, MASTER, BABY, REV, VEN, DR, PROF |
| `gender` | Gender (sex) | Registration form; plan Q9 "sex" | MALE, FEMALE, OTHER |
| `blood_group` | Blood groups | Registration and clinical forms (proposed) | A_POS, A_NEG, B_POS, B_NEG, AB_POS, AB_NEG, O_POS, O_NEG, UNKNOWN |
| `marital_status` | Marital status | Registration form (proposed) | SINGLE, MARRIED, DIVORCED, WIDOWED, SEPARATED |
| `id_type` | Identity document types | Registration form; plan Q9 optional NIC | NIC_OLD, NIC_NEW, PASSPORT, DRIVING_LICENCE, OTHER |
| `relationship` | Relationships (next of kin, emergency contact, guardian) | Registration form; plan Q9 emergency contact and guardian | SPOUSE, FATHER, MOTHER, SON, DAUGHTER, BROTHER, SISTER, GUARDIAN, RELATIVE, FRIEND, OTHER |
| `referral_source` | Referral sources | Registration form (proposed) | SELF, DOCTOR, FAMILY_FRIEND, HOSPITAL, ADVERTISEMENT, OTHER |
| `payment_method` | Payment methods | System plan, cashier screen (cash, card, transfer) | CASH, CARD, TRANSFER |
| `stock_unit` | Stock units of measure | System plan, Stores units table | G, KG, ML, L, PIECE, BUNDLE, CARTON, BOTTLE, JAR, PACK. Their codes are registered in `pharmacy.unit` |
| `appointment_cancel_reason` | Appointment cancel reasons | Appointments (proposed) | PATIENT_REQUEST, DOCTOR_UNAVAILABLE, RESCHEDULED, DUPLICATE, OTHER |
| `user_disable_reason` | User disable reasons | Admin, users (proposed) | LEFT_HOSPITAL, LONG_LEAVE, SUSPECTED_MISUSE, CONTRACT_ENDED |
| `stock_write_off_reason` | Stock write-off reasons | Stores and pharmacy adjustments (proposed) | EXPIRED, DAMAGED, SPILLAGE, THEFT_LOSS, COUNT_VARIANCE, OTHER |
| `stock_return_reason` | Stock return reasons | System plan Q19 default (Return to Head Office), pharmacy additions proposed | DAMAGED, NEAR_EXPIRY, RECALLED, WRONG_ITEM, PATIENT_RETURN, ISSUED_IN_ERROR |
| `round_missed_reason` | Missed nurse round reasons | Ward rounds, "Missed needs a reason" (values proposed) | PATIENT_AWAY_AT_THERAPY, PATIENT_REFUSED, PATIENT_SLEEPING, STAFF_SHORTAGE, OTHER |
| `count_difference_reason` | Stock count difference reasons | Store counts (proposed) | MISCOUNT, UNRECORDED_ISSUE, UNRECORDED_RECEIPT, DAMAGE, EVAPORATION_DRYING, OTHER |
| `qc_reject_reason` | Quality check reject reasons | System plan Q21 checks: identity, dirt, mould or insects, dryness | WRONG_IDENTITY, DIRT_FOREIGN_MATTER, MOULD_INSECTS, TOO_MOIST, SMELL, OTHER |
| `session_skip_reason` | Therapy session skip reasons | System plan, "skip with reason" (values proposed) | CONTRAINDICATION, PATIENT_REFUSED, PATIENT_UNWELL, ROOM_OR_STAFF_UNAVAILABLE, OTHER |
| `session_pre_check` | Checks before a therapy session | Session record (AHMS-69, values proposed, pending clinical sign-off) | PATIENT_IDENTIFIED, CONSENT, ALLERGIES, CONTRAINDICATIONS |
| `session_cancel_reason` | Therapy session cancel reasons | Session scheduler (AHMS-65, values proposed) | PATIENT_REQUEST, DOCTOR_DECISION, THERAPIST_UNAVAILABLE, ROOM_UNAVAILABLE, RESCHEDULED, OTHER |
| `session_no_show_reason` | Therapy session no-show reasons | Session scheduler (AHMS-65, values proposed) | NOT_REACHED, PATIENT_UNWELL, TRANSPORT, OTHER |
| `mar_skip_reason` | Medicine dose skip reasons | System plan MAR, "a skipped dose needs a reason" (values proposed) | PATIENT_REFUSED, FASTING, AWAY_AT_THERAPY, VOMITED, HELD_BY_DOCTOR, OTHER |
| `medicine_frequency` | Medicine frequencies | Prescription entry (AHMS-116, proposed) | ONCE_DAILY, TWICE_DAILY, THREE_TIMES_DAILY, FOUR_TIMES_DAILY, AS_NEEDED |
| `medicine_when` | When to take a medicine | Prescription entry (AHMS-116, proposed) | BEFORE_MEALS, AFTER_MEALS, WITH_MEALS, AT_BEDTIME, EXTERNAL_ONLY. `EXTERNAL_ONLY` makes a line external; do not give the code another meaning |
| `prescription_send_back_reason` | Prescription send-back reasons | Dispensing (AHMS-121, proposed, pending sign-off) | DOES_NOT_MATCH_PAPER, UNCLEAR, ALLERGY, OTHER |
| `city` | Cities | Patient contact (AHMS-46) | (no items; from the hospital) |
| `medicine_form` | Medicine forms | Stock engine (AHMS-72) | (no items; from the hospital) |
| `raw_material_kind` | Raw material kinds | Raw materials master (AHMS-21) | BARK, ROOTS, SEEDS, POWDER, OIL, MILK, GHEE, RESIN, BINDER, FRESH_LEAVES. A kind added by an admin has no default shelf life setting |
| `allergy_type` | Allergy types | Patient allergies (AHMS-46), pending clinical sign-off | (no items; from the hospital) |
| `allergy_severity` | Allergy severities | Patient allergies (AHMS-46), pending clinical sign-off | (no items; from the hospital) |
| `therapy_room_type` | Therapy room types | Therapy catalogue (AHMS-48) | (no items; from the hospital) |
| `therapy_oil` | Therapy oils | Therapy catalogue (AHMS-48) | (no items; from the hospital) |
