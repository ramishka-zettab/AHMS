# AHMS-74 · Ward setup, AHMS-79 · Bed board

Jira: https://zettabv2.atlassian.net/browse/AHMS-74, https://zettabv2.atlassian.net/browse/AHMS-79. Builds on AHMS-73 (`V048`).

**Done when:** an admin can set up the hospital's wards; the board shows bed states live; offline only the ward's main
computer changes beds.

## Decisions

| Topic | Decision | From |
|---|---|---|
| Who sets up wards | Full `settings.edit`, like the other set-up screens | Jira 74 "admin" |
| Non-paying ward | Must say for which sex | Jira 74 |
| Paying room | Adding the room adds its one bed; the bed has no number of its own on screen | Jira 74, "call patients by room number" ([PLAN]) |
| Names | Ward name and code, room number in its ward, bed number in its room: unique whatever the case | Jira 74 |
| Rates | None here; the price list holds them | Jira 74 step 2 |
| Block, unblock, reserve | Need a reason in words, kept in `bed_state_change` | Both issues |
| Occupied | Only an allocation makes a bed occupied, and its end sends the bed to cleaning. The database does it, so admission (AHMS-82) and transfer (AHMS-91) cannot forget | [PLAN] states; proposed |
| A blocked bed or one being cleaned | Takes no patient | Proposed |
| Allowed by hand | Free → reserved, blocked. Reserved → free, blocked. Cleaning → free, blocked. Blocked → free | Jira 79 step 2 |
| Who sees the board | `bed.allocate`. Limited (Reception): availability of every ward, without patients. Full: own wards, with patients; with a full `admission.create` (Doctor) every ward | data-scope.md; the doctor part is proposed |
| Who changes a bed | Full `bed.allocate`, in the wards they see | data-scope.md |
| Day x/y | Day since admission, of the days to the expected discharge; no y without that date | Jira 79; proposed reading |
| Occupied % | Occupied beds of all beds in use, blocked ones included | Proposed |
| Live | Asks again every few seconds, like the queue board | Existing pattern |
| A ward's main computer | The computer registered as "ward main" whose department is the ward's **code**. A code never changes and is unique, so a ward has one writer | Q30; `V009` allows one per department |
| Offline | That computer saves changes for upload (`ipd.bed-state`); the server refuses them from any other. All others show the board read-only | Jira 79 step 3 |
| Somebody changed the bed meanwhile | The upload is refused (`BED_CHANGED`), unless the bed is to be free and already is; the entry stays on the Sync screen for a person | As walk-ins |
| Patient into bed | Not here: admission is AHMS-82, transfer AHMS-91 | Jira |

## Steps

1. `V069`: names, state history, state rules → verify: `IpdSchemaIT`, `BedAllocationConcurrencyIT`.
2. Ward setup API → verify: `WardSetupIT`.
3. Ward setup screen → verify: Vitest, lint, build.
4. Board API, upload, list for offline use → verify: `BedBoardIT`, `BedBoardSyncIT`.
5. Board screen, online and offline → verify: Vitest; SC3 with a main computer.
6. Docs and `CHANGELOG.md` for each.

## What changed from the plan

From the review:

- A change says which state of the bed it was based on (`state_mark`), not only the state's name. Otherwise a change
  saved offline could release a reservation that someone else made since.
- The board warns when the server does not answer, keeps the board it last showed, says how old it is, and warns when
  another user's changes still wait on the same computer.
