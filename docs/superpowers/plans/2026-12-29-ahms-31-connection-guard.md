# AHMS-31, part 1: "needs connection" guard

AHMS-31 depends on AHMS-156 (local store and outbox), which is not merged. Agreed with the user on 2026-12-29: build what
does not need the outbox now, and leave AHMS-31 In Progress.

## This part

| Step | Check |
|---|---|
| `NeedsConnection` block: a screen is not opened offline; an open one is hidden, keeping what was typed | `NeedsConnection.test.ts` |
| The shell applies it to the route names in `NEEDS_CONNECTION` (`router.ts`) | one test per route |
| Offline warning on the queue board (walk-in tokens) | `QueuePages.test.ts` |
| Registration keeps its own offline warning, added in AHMS-52 | existing test |

A screen built later that needs the server (refunds, price list, discounts) is added to `NEEDS_CONNECTION` by its route
name. A new offline-tolerant screen (bed board, admit, dispense) adds its own warning banner.

## Left for part 2, after AHMS-156

Header pill with "Offline · N waiting" and "Uploading", the sync status page (queue list, last upload, clashes, devices),
the upload-overdue warning from `offline.upload_warning`, and the end-to-end test.

## Known limits

- The browser's online flag is the only signal: a reachable network with an unreachable server still counts as online.
- A dialog that is already open when the connection drops stays open above the block; its request then fails.

## Part 2: sync status page, server side

Added after part 1, because these parts of the page do not need the outbox.

| Step | Check |
|---|---|
| `/sync` replaces the placeholder: online state, open clashes, computer list with the server's upload warning | `SyncStatusPage.test.ts` |
| Each section is asked for only with its permission, and not while offline | same |

The upload warning in the list comes from the server (`offline.upload_warning`, AHMS-254), whose own tests cover the time
shift. Left for after AHMS-156: this computer's queue list and last upload, the header pill states, its own overdue
warning and the end-to-end test.
