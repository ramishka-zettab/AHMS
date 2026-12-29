# AHMS-112: clinical history API

**Goal:** `GET /api/v1/patients/{id}/history`, view-only, scoped and audited.

**Approach**
- Package `patient.history`: a `PatientHistorySource` interface, a service that merges, sorts, filters and pages, and a controller. Modules depend on `patient`, never the reverse.
- Sources now: registration and allergies (patient), visits (opd). Prescriptions, dispensing, admissions and treatments have no tables yet.
- Access: full `consultation.view` and full `patient.view`. No new permission key and no migration.

**Steps**
1. Failing `PatientHistoryIT` (order, filters, paging, scope, audit, no money) → verify: does not compile.
2. Interface, records, two patient sources, opd source, service, controller → verify: `PatientHistoryIT`, `EndpointGuardArchTest`, `PermissionKeysExistIT` pass.
3. API doc, data-scope note, changelog → verify: `./mvnw verify` passes.

**Not in scope:** the doctor screens (AHMS-139); auditing the existing profile endpoint.
