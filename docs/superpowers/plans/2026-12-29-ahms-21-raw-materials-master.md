# AHMS-21 Raw materials master and import

Source: AHMS-21 (Jira); system plan, Stores units table. Q21 (AHMS-210) and Q22 (AHMS-212) are not answered.

## Choices

- A raw material is a `pharmacy.item` plus one `pharmacy.raw_material` row (kind, reorder level). `item` is not changed,
  because AHMS-80 works on it at the same time.
- Stored in `G` or `ML` (the issue). A bundle or piece is a unit conversion whose factor is its average weight.
- Kinds are a reference list; shelf life per kind is a setting, unset (no invented values).
- `store2.view` reads, `store2.receive` writes, both with Store 2 scope. No new permission key.
- CSV only, read by a small `shared.csv.Csv`; no new dependency. The import only adds, all rows or none.
- API only: the issue asks for no screen.

## Steps

1. `CsvTest`, `RawMaterialIT` → verify: fail before the code exists.
2. `V030` (planned as `V026`, renumbered when `dev` took it), seeds, service, import, controller → verify: tests pass.
3. Docs and changelog → verify: read through.
4. `./mvnw clean verify`, security review, review rounds, PR into `dev`.

## Not done here

- Loading the hospital's real raw material list (needs Q21).
- XLSX files. Stock quantities: opening stock arrives through a receipt (AHMS-24).
