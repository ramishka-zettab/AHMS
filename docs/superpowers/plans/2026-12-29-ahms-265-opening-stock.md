# AHMS-265: opening stock in the medicine import

## Decisions (project owner, 2026-12-29)

| Question | Decision |
|---|---|
| Location | Pharmacy counter (`PH`) only |
| Missing batch or expiry | The row is rejected |
| Ledger type | `RECEIPT`, reference type `OPENING_STOCK` |
| Unit cost | The medicine's cost price, converted to the base unit |

## Choices made while building

| Choice | Why |
|---|---|
| Its own file and endpoint, not extra columns on the medicine list | Stock is added to medicines that already exist, several batches each |
| Full `inventory.receive`, no store scope (the counter has none) | It receives stock; `catalogue.manage` only maintains the list |
| An expired batch is rejected | It can never be dispensed; it comes off the shelf |
| A batch the counter already has is rejected | Importing twice must not double the stock |

## Steps

1. Excel date cells read as dates -> `SpreadsheetReaderTest`.
2. Shared header and cell rules (`ImportSheet`), used by both imports -> `CatalogueApiIT` still passes.
3. Endpoints and posting through `StockService` -> `OpeningStockApiIT`.
4. The panel on the medicines screen -> `MedicinesPage.test.ts`.
