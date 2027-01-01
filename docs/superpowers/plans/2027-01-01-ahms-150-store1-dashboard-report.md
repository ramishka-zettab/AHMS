# AHMS-150: Store 1 issue, dashboard and own-store report (SC9)

Decided with the owner on 2027-01-01: build the Store 1 request (issue/reject) screen, and add a current-stock
report next to the movements report. Not built: the "arriving from Head Office" list, which needs AHMS-145.

| # | Step | Check |
|---|---|---|
| 1 | `GET /api/v1/stores/store1/dashboard` (`store1.view` + view access to S1): items, below reorder, expiring within the `limits.expiry_warning` setting, requests to issue, and short lists of each | `Store1ScopeIT` |
| 2 | Transfer list takes an optional `from` store; a transfer hidden by scope stays 404 and is audited as a refusal | `Store1ScopeIT` |
| 3 | A store read by a user with view-only access to that store writes `STORE_VIEWED` (items, batches, dashboard, transfers, Store 1 counts) | `Store1ScopeIT` |
| 4 | Report `store-stock` (S1/S2 by scope), a snapshot of today: screen, PDF, CSV, print in three languages | `StoreStockReportIT` |
| 5 | SC9: the Store 2 keeper is refused on Store 1 APIs, search, reports and prints; each refusal audited | `Store1ScopeIT` |
| 6 | Issue end to end: request, issue by the Store 1 keeper, receive at the counter | `Store1ScopeIT` |
| 7 | Screens: dashboard on Home for a Store 1 keeper; `/stores/head-office/requests` to issue or reject; report screen hides the period for a snapshot | Vitest, browser check |

## What changed from the plan

The dashboard's low and expiring lists show every row, not a short list, so each matches its figure. Naming a store
on the transfer list without access to it is now refused rather than answered empty.
