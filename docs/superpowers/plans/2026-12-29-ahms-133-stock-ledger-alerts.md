# AHMS-133: stock ledger view, low-stock and expiry alerts

Built on the plan's unconfirmed default for hospital question Q12 (AHMS-184), on the user's instruction (2026-12-29):
warn 90 days before expiry, expired stock blocked, earliest expiry first, pharmacist sets reorder levels.

Source: prototype v10 `pharm.js`, screens `stock-ledger` and `stock-alerts`. Its 120-day window and names are demo
data. Reorder and purchase-order actions and the supplier column belong to purchasing and are not built here.

## Decisions

| Topic | Decision |
|---|---|
| Location | Pharmacy counter (`PH`) only, fixed on the server; no location parameter. Services take `locationCode` |
| Permission | New key `inventory.view` (area `pharmacy`). Default PHARMACIST only, full. A limited grant is refused |
| Warning days | Existing setting `limits.expiry_warning` (`SettingKeys.LIMITS_EXPIRY_WARNING`). No new setting |
| Today | Colombo date from the injected `Clock`. A lot is usable through its expiry date |
| Expiring | `today <= expiry <= today + days`, on hand > 0, any lot state (state shown). Setting unset: every unexpired lot, as `StockService.pick` |
| Expired | `expiry < today`, on hand > 0 |
| Low stock | Usable stock (AVAILABLE, not expired) `<=` reorder level; total on hand also shown. No level: no alert. No lots: 0. Inactive items never alert |
| Ledger order | By `stock_ledger.id` (posting order), newest first; balance is per item at the counter across lots; show `event_at` and entry time when they differ |
| Write off | Shown on expired lots to holders of `inventory.adjust`, **disabled**, with text saying it needs approval and is not available yet. Calls nothing: AHMS-129 owns write-off approval |

## Phase A (no dependency)

1. Permission: `R__core_permission_catalogue.sql`, `R__core_role_defaults.sql`, a versioned migration that inserts the
   key and grants it to an existing PHARMACIST role (`ON CONFLICT DO NOTHING`), `docs/security/rbac-permissions.md`,
   `docs/security/data-scope.md` (counter access note), `IdentitySchemaIT` expectations.
   → verify: `IdentitySchemaIT`, `PermissionKeysExistIT`.
2. `StockViewIT` first (post stock through `StockService`; `StockTestData` helpers; synthetic data):
   balances after receipt, dispense, write-off and reversal; newest balance equals the sum of `stock_balance`;
   balances right across a page boundary; back-dated `eventAt` keeps posting order; POST/PUT/PATCH/DELETE refused;
   expiry at yesterday, today, +90, +91 and the Colombo midnight boundary; changed and unset setting; empty lots
   excluded; 401; 403 without the key (one `ACCESS_REFUSED` row); limited grant 403; S1/S2 lots never appear;
   item with no counter stock is 404; bad `status` or page is 400. The test database is shared and ledger rows
   cannot be deleted: assert on the test's own items, and on summary counts as differences.
   → verify: fails for the right reason.
3. Backend in `com.zettab.ahms.pharmacy.stock`, GET only, `/api/v1/pharmacy/stock`, `inventory.view` plus full-grant
   check, `PageResult`/`PageQuery`, `JdbcTemplate` with bound parameters. Do not change `StockService`.
   - `GET /items?q=&page=&size=` — items with stock at the counter: id, code, names, base unit, on hand, usable
   - `GET /items/{itemId}/ledger?page=&size=` — `sum(qty) OVER (ORDER BY id)` computed before paging
   - `GET /items/{itemId}/lots` — batches, earliest expiry first
   - `GET /lots?status=EXPIRED|EXPIRING&page=&size=`
   - `GET /alerts` — as-of date, warning days, counts
   No unit cost in any response. → verify: `StockViewIT`, `EndpointGuardArchTest`.
4. Frontend (tests first) in `frontend/src/modules/stock/`: `StockLedgerPage` (`/pharmacy/stock`,
   `/pharmacy/stock/:itemId`: item picker, movements, batches, note that stock is never typed in) and
   `StockAlertsPage` (`/pharmacy/stock-alerts`). Two menu entries with `inventory.view`; keep edits to `menu.ts` and
   `router.ts` small. Follow `ahms-frontend-screen` (offline banner, needs connection) and `ahms-i18n-print` (all
   three locales, glossary). → verify: `npm run lint && npm test && npm run build`.
5. `docs/api/stock.md`, `docs/modules/M05-stock.md`, `CHANGELOG.md` (name the Q12 assumption and that write-off
   waits for AHMS-129). → verify: links resolve.

## Phase B (needs `pharmacy.item_reorder_level` from PR #96 on `dev`)

Do not create the table here. After #96 merges: merge `dev`; add `reorderLevel` and `low` to `/items`, `lowOnly`, the
low-stock count in `/alerts`, and the low-stock section of the alerts page. One query serves the flag and the alert.
Tests: above, equal and below the level; no lots; no level; inactive item; enough total but expired or blocked;
S2 levels never count.

## Before merge

Renumber the permission migration above the head of `dev`. `./mvnw verify`, `/security-review` (permission change),
browser check in three languages (needs the user to sign in), review loop.

## What changed from the plan

- Both phases are built on one branch: #96 merged before the PR was opened. The permission migration is `V035`.
- Low stock: an active item with a counter reorder level and no batch there is one of the counter's items (in `/items`,
  its ledger and batches empty), so it can be listed and opened.
- Lots retired by AHMS-268 have every movement reversed, so they hold nothing: they are in no batch or expiry list and
  add nothing to totals. Their entries stay in the ledger, which keeps its balance equal to `stock_balance`. The
  queries need no extra condition.
- The ledger shows who made each movement (`by`), which the plan did not list.
- `/items/{itemId}/lots` returns the item with its batches. Inactive items stay in the expiry lists, because the stock
  is on the shelf; "never alert" is applied to low stock.
