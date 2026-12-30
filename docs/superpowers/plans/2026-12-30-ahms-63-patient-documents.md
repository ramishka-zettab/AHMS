# AHMS-63: patient documents in private storage

## Design

- **Server:** SeaweedFS through the S3 API (the plan's MinIO community edition is reported archived). Decided by the user.
- **Client:** AWS SDK for Java 2 `s3` with the JDK HTTP client. Path-style; extra checksums only when required.
- **Table:** `patient.patient_document` (V010). V046 adds the content type and name checks.
- **Who:** `patient.document.view` (list, link) and `patient.document.upload`, Reception and Doctor; also a full `patient.view`. V045 grants them to existing roles.
- **Upload:** checked (size from `limits.document_max_size`, type from the first bytes), stored outside any transaction, then row and audit in one short transaction. No delete or replace.
- **Download:** a presigned GET lasting `security.document_link_validity` minutes, issued by an audited POST.
- **Keys and names:** random object key; the file name only in the database.
- **Off by default:** all `STORAGE_*` blank means 503 on file actions; partly set stops the start.
- **Request limits:** the server accepts 20 MB; the catalogue and opening-stock imports keep their 2 MB.
- **Screen:** a "Documents" card on the patient profile, following prototype v10, EN/SI/TA.

## Steps

1. Storage adapter → verify: `ObjectStorageIT` (bytes, expiry, tampering, anonymous refused).
2. Endpoints, permissions, settings, migrations → verify: `PatientDocumentIT`, `IdentitySchemaIT`, `SettingSchemaIT`, `PatientSchemaIT`.
3. Imports keep their limit → verify: the 413 tests of `CatalogueApiIT` and `OpeningStockApiIT`.
4. Compose, setup and reset scripts → verify: `scripts/tests/test-dev-scripts.sh`, start the service.
5. Screen → verify: `PatientDocuments.test.ts`, lint, build, browser check.
6. Docs and changelog.

## Out of scope

Hospital logo upload, malware scanning, delete or replace, the production storage server and proxy (AHMS-45).

## What changed from the plan

- Download opens in the same tab, not a new one: a new tab opened after waiting for the server is blocked by browsers, and the file is sent as an attachment.
- Telemetry is switched off with `-master.telemetry=false`.
