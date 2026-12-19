# AHMS-46: Patient schema

Jira: https://zettabv2.atlassian.net/browse/AHMS-46 (M03 · Sprint 3, depends on AHMS-152, decision Q9)

**Goal:** the `patient` schema exists with one permanent patient record per person, its contacts, emergency
contacts, allergies, consents and documents; the rules the database can hold are constraints or triggers with tests;
`docs/database.md` shows the patient ER diagram.

## Sources read

- Jira AHMS-46 (fields and constraints listed in the issue).
- `docs/hospital/hospital-questions.md` Q9: standard default, owner approved building on it (2026-12-19). Required at
  registration: full name, sex, date of birth or age, phone, city or address, emergency contact, paying or
  non-paying, language, allergy status. Optional: NIC, photo (separate consent). Guardian for under 18.
- [PLAN] system plan (read): one permanent number for life; likely duplicates flagged, never merged; names stored in
  Unicode as typed; orders blocked until allergy status is set; PDPA needs separate photo and research consent;
  documents in private object storage. The plan gives no patient columns and no mobile format.
- [V10] could not be read by this run (owner check prompt, see AHMS-118 history), so `opd.js` register fields were
  not read. The Jira field list is used instead.
- `docs/database.md` conventions, `V005`/`V006` migrations for style.

## Decisions

1. **One migration** `V009__patient_schema.sql` (V008 is taken by the open renumbering PR #54 for the duplicate V007).
2. **Keys:** `bigint` identity, as built tables (UUID is open point C26, AHMS-242).
3. **PID:** `patient.pid varchar(20) NOT NULL`, unique (`patient_pid_key`). Issued by the number sequence service
   (AHMS-149) inside the creating transaction. No format `CHECK`: the format is a setting (Q8). A trigger stops any
   change of `pid` once set (rule 2: the ID never changes).
4. **No hard deletes:** a trigger on every patient table rejects `DELETE` and `TRUNCATE`; `REVOKE DELETE, TRUNCATE`
   as in V005. Records stop being used by status (`patient.status`, `allergy.state`), never by deletion.
5. **Mobile format:** the issue says "10 digits (format from settings)". There is no settings storage yet (AHMS-144
   is To Do, blocked by Q26/Q33). Writing `10` into a `CHECK` would be a hard-coded value, so the database holds only
   what is format-independent: `mobile` is digits only (`^[0-9]+$`, no spaces or signs). The length and pattern check
   against the setting belongs to the registration API (AHMS-49), which validates input. Recorded as a gap in the PR
   and as a comment on AHMS-49.
6. **Required fields:** Q9's required list is enforced by the registration API (AHMS-49), because quick
   registration (`quick_registered`) may skip some. The database makes NOT NULL only what every record needs:
   `pid`, first name, sex, date of birth plus the estimated flag, language, patient type, allergy status, status.
7. **Lookup codes** are stored as item codes (`varchar(49)`, as `core.ref_item.code`), no foreign key (the item key is
   `(list_id, code)`): `title_code` (`title`), `sex_code` (`gender`), `referred_by_code` (`referral_source`),
   `city_code` (new list `city`), `relationship_code` (`relationship`), `allergy_type_code` (new list
   `allergy_type`), `severity_code` (new list `allergy_severity`). The three new lists are added to
   `R__core_reference_data.sql` with **no items**: cities and the clinical allergy categories come from the hospital
   (rule 1: no invented clinical values).
8. **Fixed values** that are rules, not admin data, are `CHECK`s: `preferred_language` `EN/SI/TA` (the three UI
   languages), `patient_type_default` `PAYING/NON_PAYING` (same values as `billing.charge.payer_type`),
   `allergy_status` `NOT_RECORDED/NONE_KNOWN/RECORDED`, `patient.status` `ACTIVE/INACTIVE`, `allergy.state`
   `ACTIVE/INACTIVE/ENTERED_IN_ERROR`, consent `type` `PDPA/PHOTO/RESEARCH`, `signed_by`
   `PATIENT/GUARDIAN/NEXT_OF_KIN`.
9. **Consent:** guardian or next of kin needs `guardian_name` (`consent_signer_name`).
10. **Contact:** one current contact row per patient (`patient_contact_patient_id_key`); history of changes is in the
    audit log. The ER draft's `o{` becomes `o|`.
11. **Who:** `allergy.recorded_by` and `patient_document.uploaded_by` reference `core.app_user(id)` (exists in V003).
12. **Optimistic locking:** `patient.lock_version bigint NOT NULL DEFAULT 0` (the name proposed in `docs/database.md`,
    confirmed here; patient is the first editable entity).
13. No Java entity or endpoint: registration API is AHMS-49. Hibernate `validate` is unaffected.

## Steps

1. Test first: `backend/src/test/java/com/zettab/ahms/patient/PatientSchemaIT.java` (extends
   `PostgresIntegrationTest`) → verify: fails before the migration (tables missing).
   - all six tables exist; a full patient with contact, emergency contact, allergy, consent and document inserts;
   - Unicode names (Sinhala, Tamil) are stored and read back unchanged;
   - duplicate `pid` rejected (`patient_pid_key`); `pid` cannot change;
   - `DELETE` and `TRUNCATE` rejected on each table;
   - invalid language, patient type, allergy status, status, allergy state, consent type, signer rejected;
   - guardian consent without a name rejected; mobile with non-digits rejected; second contact row rejected.
2. Migration `V009__patient_schema.sql` and the three empty lists in `R__core_reference_data.sql` → verify: test green.
3. Docs: `docs/database.md` patient ER diagram with columns, "Built" note, integrity rule 7 marked built for the
   unique PID, V009 named in the header text; `docs/reference-data.md` gains the three empty lists → verify: read.
4. `CHANGELOG.md` entry → verify: present.
5. `./mvnw -B verify` in `backend` → verify: output read, 0 failures, integration tests not skipped.
