# Patient documents API (AHMS-63)

Files attached to a patient (PDF, JPG, PNG), kept in private S3-compatible storage. Nothing deletes or replaces a document; a new upload is a new document.

## Permissions

| Action | Key | Also needs |
|---|---|---|
| List, download | `patient.document.view` | a full `patient.view` |
| Upload | `patient.document.upload` (the screen also needs the view key to show the card) | a full `patient.view` |

Both keys are granted to Reception and Doctor. A limited grant of any of them gets 403.

## Endpoints

| Endpoint | Does |
|---|---|
| `GET /api/v1/patients/{id}/documents?page&size` | `{documents: <page>, maxSizeMb}`, newest first. Each item: `id, name, contentType, sizeBytes, uploadedAt, uploadedBy` (the person's name). The storage key is never returned |
| `POST /api/v1/patients/{id}/documents` | Multipart field `file`. 201 with the new item |
| `POST /api/v1/patients/{id}/documents/{documentId}/link` | `{url, expiresAt}`, `Cache-Control: no-store`. The browser downloads from `url` directly |

| Status | When |
|---|---|
| 400 `validation.DocumentType` | The first bytes are not a PDF, JPEG or PNG. The file name and declared type are ignored |
| 400 `validation.DocumentTooLarge` | Larger than the `limits.document_max_size` setting (MB, default 10, at most 20) |
| 400 `validation.NotEmpty` | Empty file |
| 404 | Unknown patient, or the document belongs to another patient |
| 413 | Larger than the server accepts at all (20 MB a file) |
| 503 | Storage is not configured or did not answer. Nothing is recorded |

## Storage

- Objects are named `patient-documents/<random UUID>`. The file name is stored only in the database (folder path and hidden characters removed).
- Downloads are named `document-<id>.<ext>` and sent as attachments.
- A link works until it expires (`security.document_link_validity`, minutes, default 5). Anyone holding it can use it until then, any number of times. It is never logged; the audit records that it was issued.
- The type check says what the file claims to be. There is no malware scan.
- If the database write fails after the file is stored, the object stays in the bucket unreferenced, and its key is logged.

## Configuration

`STORAGE_ENDPOINT`, `STORAGE_BUCKET`, `STORAGE_ACCESS_KEY`, `STORAGE_SECRET_KEY`, optionally `STORAGE_PUBLIC_ENDPOINT` (the address browsers use; it is part of the link's signature) and `STORAGE_REGION`. All blank turns storage off; setting only some stops the start. SeaweedFS creates the bucket on the first upload; another S3 server needs it created first.

For production (AHMS-45): the server is not yet chosen; the proxy in front of it must add `X-Content-Type-Options: nosniff` and set `X-Forwarded-Host` itself, and allow a 21 MB request body (`spring.servlet.multipart`; nginx defaults to 1 MB); backups must include the file storage.

## Audit

Entity `patient`: `PATIENT_DOCUMENT_UPLOADED` (document id, type, size; after-hash = SHA-256 of the file), `PATIENT_RECORD_VIEWED` (`view: documents`), `PATIENT_DOCUMENT_LINK_ISSUED` (document id, minutes). No names, keys or links.
