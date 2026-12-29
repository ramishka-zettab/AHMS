# AHMS-105: transfer document engine

Backend only (REST under `/api/v1/stores/transfers`); the screens are AHMS-136.

## Decisions

Made by the user on 2026-12-29:
- A transfer is issued once. A part issue is closed; the rest needs a new request.
- On receipt only undamaged goods enter stock. Short and damaged quantities are kept on a variance record.
- The sender may reject (with a reason) and the requester may cancel, both only before issue.

Taken from the plan, Jira and the existing code:
- Direction: Store 1 or Store 2 to the pharmacy counter. Nothing in the permissions covers any other direction.
- Scope: issue and reject need full store access on the sender. The counter has no store-scope level, so acting for
  it needs `inventory.receive` as well as the transfer permission.
- `TRANSFER_OUT` is posted at issue (FEFO), `TRANSFER_IN` at receipt, at the cost of the issue.
- Number format `TR-{YYYY}-{NNNNNN}`, editable like the other sequences.

## Steps

1. `TransferIT` for states, scope, conversion, variance, retries -> verify: fails (no endpoint).
2. `V034` (request key, state protection, variance table) and the `TRANSFER` sequence -> verify: stock schema tests pass.
3. `TransferService`, `TransferController`, DTOs -> verify: `TransferIT` passes.
4. Docs and changelog; `./mvnw verify`; independent review.

## What changed from the plan

- The migration is `V034`: `dev` took `V030` (AHMS-21), `V031` (AHMS-268), `V032` and `V033` (AHMS-80) while this was in review.
- Review found that a receipt could be blocked by a lot number clash. The user chose: the goods arrive as a counter
  lot of their own, `<lot number>/<transfer number>`, in the sender lot's state.
- AHMS-268 added retired lots: a retired counter lot is no clash, and goods from a sender lot retired in transit arrive
  in quarantine (not blocked, because a blocked lot cannot be retired).
