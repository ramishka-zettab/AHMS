# Pharmacy counter stock API

Stock ledger view and expiry alerts (AHMS-133). Read only: stock changes only through documents, by
`StockService` ([module](../modules/M05-stock.md)). Errors and paging follow [conventions.md](conventions.md).

- **Permission:** a full `inventory.view` grant (by default only the Pharmacist). A limited grant is 403.
- **Location:** always the pharmacy counter (`PH`). There is no location parameter, so Store 1 and Store 2 stock is
  never returned.
- **Quantities** are in the item's base unit. **No cost** is returned.
- **Today** is the date in Colombo. A batch is usable through its expiry date.

| Call | Answer |
|---|---|
| `GET /api/v1/pharmacy/stock/items?q=&page=&size=` | Page of items that have a batch record at the counter, by English name. `q` (at most 200 characters) matches part of the code or a name. |
| `GET /api/v1/pharmacy/stock/items/{itemId}/ledger?page=&size=` | Page of movements, newest posting first |
| `GET /api/v1/pharmacy/stock/items/{itemId}/lots` | `{ "item", "lots" }`: the item and its batches with stock, earliest expiry first |
| `GET /api/v1/pharmacy/stock/lots?status=EXPIRED\|EXPIRING&page=&size=` | Page of batches with stock, earliest expiry first, each with its item. `status` is required |
| `GET /api/v1/pharmacy/stock/alerts` | `{ "asOf", "warningDays", "expired", "expiring" }`: the date and the number of batches in each list |

An item with no batch record at the counter is `404`.

- **Item:** `itemId`, `code`, `nameEn`, `nameSi`, `nameTa`, `baseUnit`, `onHand` (everything, expired and held stock
  included), `usable` (`AVAILABLE` and not expired).
- **Movement:** `id`, `eventAt`, `enteredAt`, `type`, `qty` (signed), `balance`, `lotNo`, `expiryDate`, `refType`,
  `refId`, `reversesId`, `by` (who made it: the user's display name, or the stored user id as it is when it is not a
  number or names no user). `balance` is what the counter had of the item after the entry, over all batches, in posting
  order: a back-dated `eventAt` (an offline action) does not move the entry.
- **Batch:** `lotId`, `lotNo`, `expiryDate`, `state`, `onHand`; on an item also `expired` and `expiring`.
- **Expired** is `expiryDate` before today. **Expiring** is from today to today plus the setting
  `limits.expiry_warning`, in any batch state; when the setting is not set, every unexpired batch. Both lists include
  batches of inactive items, because the stock is still on the shelf.
