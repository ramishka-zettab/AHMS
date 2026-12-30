# Patient records API (AHMS-60)

All endpoints need a **full** `patient.view` grant. The plan does not yet say what a limited grant may see (it only gives examples such as "demographics only"), so a limited grant gets 403 (owner decision, 2026-12-22). Changes also need `patient.create`.

| Endpoint | Does |
|---|---|
| `POST /api/v1/patients/search` | Page of patients. Body `{q?, patientType?, status?, page?, size?}`. A POST so no name or number is put in a URL. `q` matches name or PID; NIC from 3 digits; mobile and other phone when `q` is all digits, 3 or more |
| `GET /api/v1/patients/{id}` | Profile: demographics, contact, first emergency contact, allergy status and active allergies, privacy-notice flag, `version` |
| `PUT /api/v1/patients/{id}` | `{version, mobile, email?, address?, cityCode?, patientType, emergencyContact?}`. A stale `version` gets 409. A record that has an address or city keeps at least one |
| `POST /api/v1/patients/{id}/allergies/none-known` | Sets "no known allergies". 409 when an allergy is recorded |
| `POST /api/v1/patients/{id}/allergies` | `{substance, allergyTypeCode?, severityCode?, reaction?}`; sets the status to recorded |

Audit: `PATIENT_UPDATED` (pid, changed field names, before and after hash), `ALLERGY_NONE_KNOWN`, `ALLERGY_RECORDED` (pid, allergy id), and `PATIENT_RECORD_VIEWED` (pid, `view: profile`) each time `GET /api/v1/patients/{id}` returns a profile. A refused or unknown-patient request records no view. No values are written. The search list is not audited.

Documents on a patient have their own endpoints and permissions: [patient-documents](patient-documents.md).

## Not done

- Ward narrowing for nurses (needs admissions, AHMS-73) and session narrowing for therapists (AHMS-69).
- A rule for what limited grants may see.
