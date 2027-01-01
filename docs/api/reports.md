# Reports API (AHMS-146)

Base `/api/v1/reports`. Every endpoint needs `report.view`; each report also needs one of its own keys (403 otherwise). Rows are limited to what the signed-in user may see.

| Method and path | Parameters | Returns |
|---|---|---|
| `GET /` | `lang` | The reports this user may run: `code`, `title`, `snapshot` |
| `GET /{code}` | `lang`, `range`, `from`, `to`, `page`, `size` | `code`, `title`, `from`, `to`, `columns` (`key`, `label`, `numeric`), `rows` (a page of text cells) |
| `POST /{code}/exports` | JSON `output`, `lang`, `range`, `from`, `to` | The file |

- `lang`: `en`, `si`, `ta`. Required.
- `range`: `LAST_7_DAYS`, `LAST_30_DAYS`, `LAST_90_DAYS` (Asia/Colombo days, today included) or `CUSTOM`. `from` and `to` (`yyyy-MM-dd`, both included) are required for `CUSTOM` and refused otherwise.
- `output`: `PDF`, `CSV` or `PRINT` (the PDF, logged as a print).
- A file with more rows than `ahms.reports.max-rows` (5000) is refused with `validation.TooManyRows`; it is never cut.
- An unknown report is 404. A screen view writes an audit row; an export or print also writes a print-log row, and if that fails no file is sent.

## Reports

| Code | Needs | Columns |
|---|---|---|
| `store-stock` (AHMS-150) | `store1.view` or `store2.view`, with the store | Store, item code, item, batch, expiry, quantity, unit, note (expired, expiring, held, low). No cost |
| `store-stock-movements` | `store1.view` or `store2.view`, with the store | Time, store, item code, item, batch, movement, quantity, unit. No cost |

A report with `snapshot: true` (`store-stock`) is of today: `range`, `from` and `to` are ignored, and `from` and `to` in the answer are today.
