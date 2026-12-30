# AHMS-142: Store 1 item import and stock view

Agreed with the user: a product that is not in the medicine catalogue is reported and skipped, never created.

## Choices
- Store 1 items are catalogue medicines (`pharmacy.item`); transfers to the counter use the same item.
- `pharmacy.store1_item` (V050) keeps the unit and carton size. Not a unit conversion: editing a medicine deletes
  conversions it does not use.
- Reorder level goes in `pharmacy.item_reorder_level` for `S1`, in the base unit.
- File columns: `name_en, unit, carton_size, reorder_level`; `carton_size` and `reorder_level` are in `unit`.
  Importing again updates the listed items; unlisted ones are left alone. Q19 is not approved: the layout is ours.
- The view reuses `StockViewService` for location `S1`. Import needs `store1.receive` and full S1 access.

## Steps
1. Migration and `Store1ApiIT` -> verify: tests fail.
2. Import and view endpoints -> verify: `Store1ApiIT` passes.
3. Screen at `/stores/head-office`, three languages -> verify: lint, tests, build, browser check.
4. CHANGELOG, `docs/database.md`, `docs/modules/M05-stock.md`.

## Left to later tasks
Receiving stock (AHMS-145), returns (AHMS-147), issue, dashboard, report and admin view logging (AHMS-150).
