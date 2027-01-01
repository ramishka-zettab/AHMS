# Packages API

AHMS-53. Two groups under `/api/v1/treatment`: the packages the hospital sells, and the packages sold to patients.

## Package catalogue: full `settings.edit`

| Endpoint | What it does |
|---|---|
| `GET /packages` | every package, in use or not, by English name, with today's `price` (null before its first date) |
| `POST /packages` | 201 with the package. 409 when the name is taken |
| `PUT /packages/{id}` with `lockVersion` | the package as changed. 409 when the name is taken or someone else changed it first; 404 when unknown |

Body: `{nameEn, nameSi, nameTa, days, sessions, priceItemId, active, lockVersion}`. `days` 1 to 365, `sessions` 1 to 999;
`priceItemId` is a price list item of the category `PACKAGE`. There is no delete. A change reaches later sales only.
Audit: `PACKAGE_CREATED`, `PACKAGE_CHANGED`.

## Packages sold to patients

| Endpoint | Permission | What it does |
|---|---|---|
| `POST /entitlements/search` `{pid, state, page, size}` | `package.sell`, full or limited | a page of sold packages, newest first. `pid` is a full patient number, `state` one of the states below; both optional |
| `POST /entitlements/lookup` `{pid}` | full `package.sell` | the patient's name, today's visits, the packages in use and `validityDays`. 404 when no patient has the number |
| `POST /entitlements` `{visitId, packageId, requestKey}` | full `package.sell` | sells one package: 201 with the sold package |
| `POST /entitlements/{id}/cancel` `{reason}` | full `package.cancel` | cancels an unused package and reverses its charge; again changes nothing |

Patient numbers travel in the body, never in the URL.

**Sold package:** `{id, entitlementNo, pid, patientName, packageNameEn, packageNameSi, packageNameTa, sessionsTotal,
sessionsUsed, validFrom, validTo, state, charged, cancellable}`.

**States,** worked out when read, first match wins: `CANCELLED`, `USED_UP`, `EXPIRED` (after `validTo`), `NEARLY_USED` (at
most `limits.package_nearly_used` sessions left), `ACTIVE`.

**Sale**
- `requestKey` is made once per sale. The same request again returns the same package; the key with another visit or
  package is 409.
- One `PACKAGE` charge goes to billing in the same transaction. `charged` is false for a non-paying patient, unless the
  setting `money.non_paying_charges_package` says otherwise.
- 400 by field: `visitId` `Unknown` (not a visit of today), `packageId` `Unknown` (not in use), `priceItemId` `NoPrice`,
  `patientId` `Unknown` (the record is not active), `packageValidity` `NotSet` (no admin set `limits.package_validity`).

**Cancel** is 409 when a session was used, when more than `limits.package_cancel_window` days passed since the sale, when
that setting is not set, or when the charge is already on an invoice.

Audit: `PACKAGE_SOLD`, `PACKAGE_CANCELLED`, `PACKAGE_SESSION_USED` with ids only, never the reason; a lookup or search by
patient number writes `PATIENT_RECORD_VIEWED`.
