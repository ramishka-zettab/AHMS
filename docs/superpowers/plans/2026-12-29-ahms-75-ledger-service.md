# AHMS-75 · Stock ledger service: plan

Goal: one service for every stock change (atomic, FEFO, expiry block, average cost), on the V024 tables.

| # | Step | Check |
|---|------|-------|
| 1 | Migration `V026`: `stock_cost`; ledger `unit_cost`, `posting_key`, `line_no` | `StockSchemaIT` red, then green |
| 2 | Types and stubbed service; unit, service and concurrency tests | the new tests fail against the stubs |
| 3 | `StockMath`: exact unit conversion, cost per base unit, moving average | `StockMathTest` |
| 4 | `StockService.post`, `pick`, `reverse` | `StockServiceIT` (including the plan's CH-2311/2402/2409 case), `StockConcurrencyIT` |
| 5 | Single-writer test, docs, changelog, full `verify` | `StockLedgerSingleWriterTest`, read the output |

## Decisions
- The service does not lock `stock_balance` rows (the application role will have no write right there). It locks the
  `stock_cost` row of each item and location, then the lots by id.
- Stock never goes below zero; an offline shortfall becomes a sync conflict in the uploading module.
- Reversal is included although the issue does not list it, so corrections also go through the service.

## What changed from the plan
Review showed that adjusting the moving average backwards on reversal leaves wrong costs behind in several cases. A
reversal now recalculates the average from the standing ledger entries of the item at that location.
`reverse` takes all the entries of a document in one call, to keep one lock order.
