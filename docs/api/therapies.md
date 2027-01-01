# Therapy catalogue API

AHMS-48. Every call needs a **full** `settings.edit` grant.

| Endpoint under `/api/v1/treatment` | What it does |
|---|---|
| `GET /therapies` | every therapy, in use or not, by English name, with today's `price` (null before its first date) |
| `POST /therapies` | 201 with the therapy. 409 when the name is taken |
| `PUT /therapies/{id}` with `lockVersion` | the therapy as changed. 409 when the name is taken or someone else changed it first; 404 when unknown |

Body: `{nameEn, nameSi, nameTa, durationMinutes, roomType, staffCount, priceItemId, defaultOil, defaultTemperatureC, usesHeat, active, lockVersion}`.

- `durationMinutes` 10 to 180, `staffCount` 1 to 4, `defaultTemperatureC` above 0 up to 100 with one decimal.
- `roomType` and `defaultOil` are active items of the reference lists `therapy_room_type` and `therapy_oil`; a therapy may
  keep one that was deactivated later. `priceItemId` is a price list item of the category `THERAPY`.
- `nameSi`, `nameTa`, `defaultOil` and `defaultTemperatureC` are optional. `active` left out keeps it as it is (new: true).
- `usesHeat` (required, AHMS-69): its sessions start only within the blood pressure limits `ward.heat_bp_*`.
- There is no delete. The price is changed on the [price list](price-list.md).
- Audit: `THERAPY_CREATED`, `THERAPY_CHANGED` with the id and the names of the changed fields.
