# M05 · Stock (ledger service)

- **Jira:** AHMS-72 (schema), AHMS-75 (service), AHMS-133 (ledger view and alerts), AHMS-268 (retiring a lot)
- **Owner:** M1

## Purpose
The pharmacy counter (`PH`), Store 1 (`S1`) and Store 2 (`S2`) share one stock engine. Every stock change goes through
`com.zettab.ahms.pharmacy.StockService`; other modules never write the tables.

## Ledger view and alerts (AHMS-133)
Read only, for the pharmacy counter (`PH`): the screens `/pharmacy/stock` and `/pharmacy/stock-alerts` over
[`/api/v1/pharmacy/stock`](../api/stock.md), in `com.zettab.ahms.pharmacy.stock`. They need a full `inventory.view`
grant and return no cost. Low stock is usable stock at or below the counter's reorder level in the medicine
catalogue. A retired batch holds nothing, so only its ledger entries show. Write off is disabled until approvals exist
(AHMS-129).

## Head Office store item list and stock view (AHMS-142)
The screen `/stores/head-office` for Store 1 (`S1`). Read with `store1.view` and view access to the store.

| Endpoint under `/api/v1/stores/store1/items` | Permission | Also needs |
|---|---|---|
| `GET /?q=&page=&size=` | `store1.view` | view access to `S1` |
| `GET /{itemId}/lots` | `store1.view` | view access to `S1` |
| `POST /import/check`, `POST /import` (multipart `file`) | `store1.receive` | full access to `S1` |

The file is CSV or XLSX with `name_en, unit, carton_size, reorder_level`; the last two are counted in `unit`, which is
one of the medicine's own units. A name that is not an active catalogue medicine is rejected. Importing again updates
the listed items and leaves the others. The import adds no stock: receiving is AHMS-145. The column layout is ours
until the hospital answers Q19.

## Store 1 dashboard and requests (AHMS-150)
- `GET /api/v1/stores/store1/dashboard` (`store1.view`, view access to `S1`): counts of items, items at or below their
  reorder level, expired or expiring batches (`limits.expiry_warning`) and, with `transfer.receive`, requests waiting,
  with every low and expiring row and the latest 5 requests. Shown on Home to a full `store1.view` grant.
- `GET /api/v1/stores/transfers?from=S1` is refused (403, audited) without view access to the store, except for the
  receiving counter.
- `/stores/head-office/requests` (`store1.issue` and `transfer.receive`) issues or rejects the waiting requests with the
  [transfer](#transfers-ahms-105) endpoints; buttons need a full `transfer.issue` grant.
- A read of `S1` items, batches, dashboard, counts or transfers by a user with view-only access to the store writes a
  `STORE_VIEWED` audit row. A transfer outside the caller's scope answers 404 and writes `ACCESS_REFUSED`.
- Not built: the list of Head Office notes on the way (AHMS-145).

## API group
The stock service is Java only; [transfers](#transfers-ahms-105) have their own HTTP endpoints (Store 1 issues on a screen; the counter's side has none yet), and counter stock can be [read over HTTP](../api/stock.md). **The caller checks the permission and the store scope**
(`DataScope.requireStore`); the service has no signed-in user.

- `List<PostedMovement> post(StockPosting)`: all movements or none, in the caller's transaction.
- `Pick pick(itemId, locationCode, qty, unitCode)`: which lots to take, earliest expiry first. A suggestion only.
- `List<PostedMovement> reverse(ledgerIds, refType, refId, userId)`: the opposite entries at the same cost, audited.
- `void retireLot(lotId, reason, userId)`: takes a lot out of use for good, audited.

## Rules
1. **One call per document.** All lines of a document go in one `post`, and all entries being corrected in one
   `reverse`, so locks are taken in one order. A transaction that makes several calls (or audits in between) can still
   meet a deadlock; PostgreSQL then aborts it whole, and retrying with the same key is safe.
2. **Retries.** The idempotency key covers the whole posting. The same key and lines returns the first result; the same
   key with another document, lot, expiry, type, quantity or cost is refused (`KEY_REUSED`). Keys starting with `reversal-of-` are reserved.
3. **Quantities** are converted to the base unit exactly (3 decimals at most), never rounded.
4. **Expiry.** A lot is usable through its expiry date (Colombo time). `eventAt` is set only when uploading an offline
   action, or when posting again a movement reversed to correct a lot, never from user input: expiry is judged on that
   day.
5. **Usable lots only** (AVAILABLE and not expired) for dispense, sale, MAR use, transfer out, production consume and
   for taking stock out on a ward issue or return. There is no override. Write-off, supplier or Head Office return and
   count adjustment work on any lot.
6. **Never below zero.** An offline upload that finds too little stock gets `INSUFFICIENT`; the uploading module keeps
   it as a `STOCK` conflict (AHMS-121).
7. **A refusal ends the transaction.** It marks the caller's transaction for rollback, so pick again and retry in a
   new one.
8. **Near expiry** follows the setting `limits.expiry_warning`; when it is not set, every lot is flagged.

Movement types are documented on `MovementType`. Refusals are `StockRefusedException` with a `Reason`; bad input is
`InvalidInputException`.

## Correcting a wrong expiry date
A lot's expiry never changes. To correct one:
1. `reverse` every movement posted to the lot that is not reversed yet, **those that took stock out first, then those
   that brought it in**. The entries are undone in the order given, and this order never takes the lot below zero.
2. `retireLot` with the reason (kept on the lot; no patient or other personal details).
3. `post` the receipt again with the same lot number, the right expiry and a **new** idempotency key. A raw lot goes
   back in as `QUARANTINE`.
4. `post` again, against the new lot, every dispense, sale, issue or other movement that really happened. **Skipping
   this leaves stock on the books that is not on the shelf.** Set `eventAt` to the time of the original movement, as
   recorded, so expiry is judged on that day. A quarantined lot cannot be dispensed, issued, transferred or consumed,
   so for a raw lot this step waits until it is released again (AHMS-27, not built yet); until then the books show more
   than the shelf holds.

**The correction can change cost.** A movement posted again takes the average cost of today, not the cost of the
original entry, so the average and the stock value can differ afterwards. Finance has to decide whether that is
acceptable (AHMS-269).

A movement made after the right expiry date is refused (`EXPIRED`): expired goods were given out, which a person has to
follow up. Bring on hand to the shelf quantity with a `COUNT_ADJUSTMENT`. Records that other modules link to the old
entries (a dispensing, a charge) stay linked to them; the module that owns them decides how to point to the new ones.

A lot can be retired only when every movement on it is reversed, so a used-up lot is not enough on its own. A blocked
or rejected lot cannot be retired (the number could come back as available). A retired lot takes no movement
(`NOT_AVAILABLE`) and cannot be brought back. Lots are per location, so goods already transferred are corrected at each
place.

## Average cost
Moving average per item and location, LKR per base unit, 4 decimals, over everything on hand there (held and expired
stock included). Receipts, transfers in and production output with a cost move it; every entry keeps the cost it was
posted at; a cost given per another unit is first turned into a cost per base unit, to 4 decimals. An unknown cost
never counts as zero. A reversal recalculates the average from the ledger as if the reversed
entries had never been posted, so reversing any type can move it, and it is unknown when no standing receipt has a
cost. The finished batch of a production needs the consumed cost, so production posts twice: consume, then produce.

## Transfers (AHMS-105)
Stock moves from Store 1 (`S1`) or Store 2 (`S2`) to the pharmacy counter (`PH`) only by a transfer document.

`REQUESTED` -> `ISSUED` or `PART_ISSUED` -> `RECEIVED`; before issue also `REJECTED` (by the sender, with a reason) or
`CANCELLED` (by the counter). The last three states are final.

| Endpoint under `/api/v1/stores/transfers` | Permission | Also needs |
|---|---|---|
| `POST /` `{requestKey, fromLocation, toLocation, lines:[{itemId, qty, unitCode}]}` | `transfer.request` | the counter |
| `POST /{id}/issue` `{lockVersion, lines:[{lineId, qty, unitCode}]}` | `transfer.issue` | full access to the sender |
| `POST /{id}/reject` `{lockVersion, reason}` | `transfer.issue` | full access to the sender |
| `POST /{id}/cancel` `{lockVersion}` | `transfer.request` | the counter |
| `POST /{id}/receive` `{lockVersion, lots:[{lineId, lotId, qtyReceived, qtyDamaged, unitCode}]}` | `transfer.receive` | the counter |
| `GET /`, `GET /{id}` | `transfer.receive` | rows are limited to the caller's ends; the list takes `status` and `from` (`S1` or `S2`) |

- **The counter** has no store-scope level: acting for it means holding `inventory.receive`.
- **Seeing.** A store's transfers are seen with view access to that store; the counter's with `inventory.receive`.
  Others get 404. Neither end sees the other's stock, only the lots on the document.
- **Issue** happens once. Every line is listed (0 sends none). Lots are drawn earliest expiry first and leave the sender
  then; asking for more than usable stock is refused. Less than requested makes it `PART_ISSUED`, and the rest needs a
  new request.
- **Receipt** lists every drawn lot; `qtyDamaged` is part of `qtyReceived`. Only undamaged goods enter counter stock, at
  the cost they were issued at and in the sender lot's current state. Short and damaged quantities go to
  `pharmacy.transfer_variance` for review (the review itself is not built).
- **Retries.** The same `requestKey` returns the first transfer. The other actions carry `lockVersion`; a repeat is 409.
- **Numbers** come from the `TRANSFER` sequence. **Offline:** needs a connection; offline upload is not built.
- **Lot clash.** If the counter already has that lot number with another expiry, or has it usable while the sender has
  since held it, the goods arrive as a lot of their own, `<lot number>/<transfer number>`, in the sender lot's state.
  Retired counter lots do not count. Goods from a sender lot retired since issue (a wrong expiry date) arrive as
  `QUARANTINE`, so the receiving lot can be corrected the same way.

## Stock counts (AHMS-109)
A count checks the shelf against the system for one location, and is the only way a `COUNT_ADJUSTMENT` is posted.

| Path | Key |
|---|---|
| `/api/v1/pharmacy/counts` (`PH`) | `inventory.adjust` |
| `/api/v1/stores/store1/counts` (`S1`) | `store1.count` |
| `/api/v1/stores/store2/counts` (`S2`) | `store2.count` |
| `/api/v1/stock-counts` | `stock.count.approve` |

Each location path has `POST /` `{blind}`, `GET /`, `GET /{id}`, `PUT /{id}/lines`
`{lockVersion, lines:[{lineId, qtyCounted, unitCode, reasonCode}]}`, and `POST /{id}/finish` and `/{id}/cancel`
`{lockVersion}`. The approval path has `GET /` (awaiting), `GET /{id}`, and `POST /{id}/approve` and `/{id}/reject`.

`OPEN` → `POSTED` (every difference within tolerance, or none) or `AWAITING_APPROVAL` → `POSTED` or `CANCELLED`.

- **Sheet.** Every lot with stock, including expired and held lots. A location has one unfinished count.
- **Lines.** Save them as they are counted. A save with `qtyCounted` null changes only the reason.
- **Blind.** `qtyExpected` and `difference` are null on the counting paths until the count is posted. The approval
  path shows them once the count is finished.
- **Cancel.** Counters cancel only an open count; a finished one is decided on the approval path, by someone who
  did not start it, finish it or enter a quantity in it, with a full grant. `recount` there marks lots that moved since they were counted.
- **Finish.** Every line must be counted (400). A lot that moved after its quantity was entered is marked `recount`
  and must be entered again (409). A difference needs a reason from `count_difference_reason` (400, one field per line).
- **Tolerance.** A percentage of each line's expected quantity: `limits.count_tolerance_raw` for raw materials,
  `limits.count_tolerance_labelled` for everything else; not set means 0. One line above it holds the whole count.
  The values are the plan's defaults until Q25 is confirmed.
- **Approve.** Posts the differences as counted, even if stock has moved since; refused (409) if a lot no longer holds
  enough, and the count can then be rejected.
- **Scope.** Counting in a store needs full access to it; approving needs sight of it.
- **Not built:** screens, monthly and weekly reminders, offline counting.

## Not here
Dispensing with its charge and allergy check
(AHMS-121), returns and approvals (AHMS-129), changing a lot's state (AHMS-27).

## Waiting for the hospital (Q12, AHMS-184)
Built on the plan's defaults. Finance should confirm: average per location rather than hospital-wide, and the treatment
of receipts without a cost. Also open: whether a pharmacist may choose a later-expiring lot (the service allows it).
