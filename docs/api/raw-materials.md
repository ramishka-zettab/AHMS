# Raw materials API (AHMS-21)

Raw materials of the manufacturing store. Each is an item of the shared stock engine (`pharmacy.item`) plus a kind and
a reorder level. Stock is kept in grams or millilitres. Errors use the shape in [conventions](conventions.md).
There is no screen yet. Online only.

## Calls

| Call | Permission | Store 2 access | Result |
|---|---|---|---|
| `GET /api/v1/pharmacy/raw-materials?page=&size=` | `store2.view` | View | one page, by English name |
| `GET /api/v1/pharmacy/raw-materials/{id}` | `store2.view` | View | one material |
| `POST /api/v1/pharmacy/raw-materials` | `store2.receive`, full | Full | `201` the new material |
| `PUT /api/v1/pharmacy/raw-materials/{id}` | `store2.receive`, full | Full | the changed material |
| `POST /api/v1/pharmacy/raw-materials/import?dryRun=` | `store2.receive`, full | Full | a report |

## Material

```json
{
  "code": "BARK-001", "nameEn": "Example bark", "nameSi": null, "kind": "BARK",
  "baseUnit": "G", "boughtUnit": "KG", "bundleWeight": null, "pieceWeight": null, "reorderLevel": 5000,
  "containsMetal": false, "visha": false, "externalOnly": false, "active": true, "lockVersion": 0
}
```

- `code` is letters, digits, `_` and `-`. It and `baseUnit` (`G` or `ML`) never change.
- `nameSi` is the local Sinhala name. `kind` is a code of the reference list `raw_material_kind`.
- `boughtUnit`: `G` or `KG` for grams, `ML` or `L` for millilitres; `BUNDLE` or `PIECE` only for grams and only with its
  weight.
- `bundleWeight`, `pieceWeight`: average grams of one, above 0, at most three decimals.
- `reorderLevel`: in the base unit; may be null.
- `containsMetal`, `visha`, `externalOnly` must be sent: there is no default.
- A response also has `id` and `defaultShelfLifeDays`: the setting `limits.shelf_life_<kind>`, or null when not set.
- `PUT` sends the whole material with the `lockVersion` that was read; a stale one is `409`. A code in use is `409`.

## Import

Body: `Content-Type: text/csv`, UTF-8 (in Excel: "CSV UTF-8"), at most 1 MB and 2000 rows. The first line must be:

```
code,name_en,name_si,kind,base_unit,bought_unit,bundle_weight_g,piece_weight_g,reorder_level,contains_metal,visha,external_only
```

The last three columns are `yes`/`no` (or `true`/`false`). `reorder_level` is in the base unit.

- `dryRun` is **true unless `dryRun=false` is sent**.
- The import only adds. A code already in the system, or twice in the file, rejects the row.
- If any row is rejected, nothing is written.

```json
{ "dryRun": true, "accepted": 1, "rejected": 1, "imported": 0,
  "rows": [ { "line": 2, "code": "BARK-001", "errors": [] },
            { "line": 3, "code": "BARK-002", "errors": [ { "field": "kind", "messageKey": "validation.Unknown" } ] } ] }
```

A file that cannot be read at all is `400` with `field` `file`: `validation.NotBlank`, `Size`, `Encoding`, `Csv` or
`Header`.
