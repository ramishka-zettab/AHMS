# Wards, rooms, beds and the bed board API

AHMS-74 (setup) and AHMS-79 (board). All routes are under `/api/v1/ipd`. Errors have the [standard shape](conventions.md).

## Setup

Full `settings.edit`. Every change is audited (`WARD_CREATED`, `ROOM_CHANGED`, `BED_STATE_CHANGED` and so on).

| Method and path | Body | Success |
|---|---|---|
| `GET /wards` | | 200, every ward with its rooms and beds, also those not in use |
| `POST /wards` | `{ code, name, wardType, sexCode, active }` | 201 `{ id }` |
| `PUT /wards/{id}` | the same and `version` | 204 |
| `POST /wards/{id}/rooms` | `{ roomNo, airConditioned, active }` | 201 `{ id }` |
| `PUT /rooms/{id}` | the same and `version` | 204 |
| `POST /rooms/{id}/beds` | `{ bedNo, active }` | 201 `{ id }` |
| `PUT /beds/{id}` | the same and `version` | 204 |
| `POST /beds/{id}/state` | `{ from, to, reason }`; only to or from `BLOCKED` | 204 |

- `wardType` is `PAYING` or `NON_PAYING`; a non-paying ward needs `sexCode` (reference list `gender`).
- Adding a room to a paying ward adds its one bed. Another is refused (`validation.OneBed`).
- A name or number in use is `validation.NameTaken`; a changed `code` or `wardType` is `validation.Immutable`; taking an
  occupied bed, its room or its ward out of use is `validation.Occupied`.
- 404 for an unknown id, 409 when someone else changed the row first.
- No rate is stored or returned: room rates are on the [price list](price-list.md).

## Bed board

`bed.allocate`; what a user sees is in [data scope](../security/data-scope.md#bed-board-ahms-79).

| Method and path | Does |
|---|---|
| `GET /bed-board` | `{ patients, canChange, wards: [{ code, name, wardType, sexCode, beds: [{ id, roomNo, airConditioned, bedNo, state, reason, patient }] }] }`. Only what is in use |
| `POST /bed-board/beds/{id}/state` | `{ from, to, reason }`, 204. Needs the full grant |

- `patient` is `{ pid, name, day, days }` or null. `day` counts from the day of admission as 1; `days` is the length of the
  stay up to the expected discharge, or null when none is expected.
- `patients` is false when patients and reasons are left out, `canChange` when the user may only look.
- Allowed by hand: `FREE` to `RESERVED` or `BLOCKED`, `RESERVED` to `FREE` or `BLOCKED`, `CLEANING` to `FREE` or `BLOCKED`, `BLOCKED` to `FREE`.
  `OCCUPIED` comes and goes with the patient only. Reserving, blocking and unblocking need a `reason` of at most 200 characters.
- 409 when the bed is no longer in the state `from`. Freeing a bed that is already free changes nothing and succeeds.

## Offline upload

Change type `ipd.bed-state`, payload `{ bedId, from, to, reason }` ([upload](sync-upload.md)). Accepted only from the main
computer of the bed's ward: registered as ward main, with the ward's code as its department (any case).

| Refusal code | When |
|---|---|
| `NOT_WARD_MAIN` | the computer is not the main computer of that ward |
| `BED_CHANGED` | the bed is no longer as the person saw it |
| `NOT_FOUND` | no such bed in use in a ward the user sees |
| `VALIDATION_FAILED`, `FORBIDDEN` | a wrong change or a missing reason; no full `bed.allocate` |
