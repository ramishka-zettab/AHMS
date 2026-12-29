# AHMS-260 (part 1): upload author and device credential

The first of the steps towards offline walk-in (AHMS-100).

## Steps

1. Upload requires `X-Device-Credential` to be that of the active device named in the batch → verify:
   `SyncUploadIT`, missing, wrong and other-device credentials get 403 and record nothing.
2. Each change carries `enteredBy`; a batch with any other user's change is refused → verify: `SyncUploadIT`
   (403 for another author, 400 when absent).
3. The client sends both → verify: `uploadApi.test.ts`, offline Chrome test.

No migration. The permission check and audit already use the signed-in user, who is now always the author.

## Not in this part

- Recovering entries after a forgotten password, and one person's entries holding up a shared computer
  (issue scope 4). Both need a decision.
- Switching the device API on outside `local` and `test` (scope 5): a deployment decision.
- The pull API still checks the computer's name only.
