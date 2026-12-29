# AHMS-80: medicine catalogue, units and spreadsheet import

Sources: the Jira issue, the system plan (Pharmacy), prototype v10 (`pharm.js`), Q12 (standard default, not yet
approved by the hospital).

## Decisions where the sources are silent or differ

| Point | Built | From |
|---|---|---|
| Price unit | cost and selling price per dispensing unit | v10 charges price x dispensed quantity |
| "Conversion 1-500" | the bought-to-base factor only; maximum is a setting | v10 `readItem` |
| Item code | generated, `MED-{NNN}`, an admin-editable number format | v10 |
| Who maintains | new key `catalogue.manage`, Pharmacist | plan sitemap, v10 menu |
| First use (form lock) | the item has a lot or a transfer line | to extend when prescriptions exist |
| XLSX | Apache POI 6.0.1 | project owner, 2026-12-29 |
| Opening stock | not imported; AHMS-265 | the stock posting service (AHMS-75) was not on `dev` when this was built |

## Steps

1. Schema (`V030`, `V031`) and seeds -> `CatalogueSchemaIT`, `IdentitySchemaIT`, `SettingSchemaIT`.
2. Rules shared by form and import -> `ItemValidatorTest`.
3. CSV/XLSX reader with limits -> `SpreadsheetReaderTest`.
4. Endpoints and import -> `CatalogueApiIT`.
5. Screen and import dialog, en/si/ta -> Vitest.
6. Docs, full build, security review, review loop.
