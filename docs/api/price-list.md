# Price list API

AHMS-86. What can be charged and its price from each date. Every call needs a **full** `settings.edit` grant.

| Endpoint under `/api/v1/billing` | What it does |
|---|---|
| `GET /price-items` | every item with today's `price` (null before its first date) and the `pending` change, if any |
| `POST /price-items` `{category, nameEn, nameSi, nameTa, price: {amount, effectiveFrom, reason}}` | 201 `{id}`. 409 when the name is already in the category |
| `GET /price-items/{id}/prices` | history, latest start first, with `previousAmount`, who (id and name) and when |
| `POST /price-items/{id}/prices` `{amount, effectiveFrom, reason}` | 201. `status` is `APPROVED`, or `PENDING` when the change is above the setting. 409 while one is waiting |
| `POST /prices/{versionId}/approve` | by a second person; 409 for the proposer, when already decided, or when the start date has passed |
| `POST /prices/{versionId}/reject` | also how the proposer withdraws |

- `category`: `CONSULTATION`, `BED`, `SERVICE`, `THERAPY`, `PACKAGE`, `OIL`. Medicines are not on this list.
- `amount`: LKR, 0 or more, at most 2 decimals. `reason` is required. `effectiveFrom` is today or later, up to the year 9999.
- **Approval:** needed when the change is more than `limits.price_change_approval` percent of the price today or of the
  price it replaces; also for any change from 0, and for any change if the setting is empty. A first price needs none.
  An item that has not started yet is compared with
  the price it starts at. Several changes each under the limit add up without approval. A new item needs no approval,
  so whoever can also change the consultation price setting can point it at a new item without a second person.
  The same person can raise the approval limit in the settings, change a price and restore the limit.
- Audit: `PRICE_ITEM_CREATED`, `PRICE_CHANGED`, `PRICE_PROPOSED`, `PRICE_APPROVED`, `PRICE_REJECTED`, with ids only.
- A charge takes the price in force on its service date and keeps it. The consultation settings
  `money.consultation_price_item` and `money.consultation_follow_up_price_item` hold an item's `id`.
