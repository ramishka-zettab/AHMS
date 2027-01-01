# AHMS-109: stock count engine

API only. Q25 is not confirmed (AHMS-219): the plan's default is used and the tolerance is read from settings.

## Decisions (agreed with the user)

- New permission `stock.count.approve` (ADMIN, full) approves or rejects a count above tolerance.
- If a counted lot moved between entering its quantity and finishing, finishing is refused until it is counted again.
- No screens, no monthly or weekly reminders, no offline counting.

## Rules

- A sheet lists every lot with stock at one location (`PH`, `S1`, `S2`), including expired and held lots.
- One unfinished count per location, so two counts never adjust the same difference twice.
- `qty_expected` is the stock on hand when the quantity is entered.
- Every line must be counted; a difference needs a reason from `count_difference_reason`.
- A line is within tolerance when `|counted - expected| <= expected * tolerance%`. Raw materials use
  `limits.count_tolerance_raw`, everything else `limits.count_tolerance_labelled`; not set means 0.
- All lines within: differences post at once as `COUNT_ADJUSTMENT`. Any line above: nothing posts until approval.
- Blind count: counters do not see expected quantities while the count is open.

## API

| Path | Key |
|---|---|
| `/api/v1/pharmacy/counts` | `inventory.adjust` |
| `/api/v1/stores/store1/counts` | `store1.count` |
| `/api/v1/stores/store2/counts` | `store2.count` |
| `/api/v1/stock-counts` (awaiting list, view, approve, reject) | `stock.count.approve` |

Counter paths: `POST /`, `GET /`, `GET /{id}`, `PUT /{id}/lines`, `POST /{id}/finish`, `POST /{id}/cancel`.

## Steps

1. Migration `V054` (count columns, one unfinished count per location) and `V055` (permission) → verify: `StockCountIT`, `IdentitySchemaIT`.
2. `StockCountIT`, failing → verify: run it.
3. `StockService.holdLots`, `StockCountService`, controllers → verify: `StockCountIT` passes.
4. Docs, permission table, changelog → verify: `./mvnw verify`, frontend lint, test, build.

## What changed from the plan

From the review: counters cancel only open counts; a blind count stays hidden from counters until it is posted; nobody
decides a count they started, finished or entered a quantity in, and a limited grant cannot decide; the approver sees which lots moved.
