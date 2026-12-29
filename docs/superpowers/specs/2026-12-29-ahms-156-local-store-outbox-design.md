# AHMS-156: Client encrypted local store and outbox, design

Jira: https://zettabv2.atlassian.net/browse/AHMS-156 · Branch `feature/AHMS-156-local-store-outbox` ·
Plan: [../plans/2026-12-29-ahms-156-local-store-outbox.md](../plans/2026-12-29-ahms-156-local-store-outbox.md)

**Status:** decided. The user chose the recommendation for [decisions](#decisions-for-the-user) 1, 2, 4 and 6 on 2026-12-29; 3, 5 and 7 follow the
recommendation unless the user says otherwise. The backend issue from decision 1 is AHMS-260.

## Sources read

- Jira AHMS-156 and its comment; AHMS-157, 256, 250, 31, 257, 28, 42, 155 and 137 for their borders.
- [PLAN] system plan, Offline section, decisions Q3, Q4 and Q30 (opened and read). [V10] and [V9] were not opened.
- [ADR-0002](../../decisions/ADR-0002-offline.md) (**Proposed**; we build on option A). Q3 and Q30 are standard defaults the
  hospital has not approved (AHMS-161, AHMS-223); Q4 is answered.
- `docs/api/{auth,sync-upload,sync-pull,temp-numbers,patient-registration}.md`, `docs/modules/sync-device.md`, the `sync` and
  `patient` server code, and `frontend/src/core`.

What the plan asks for: every change is saved on the computer first and queued; it "shows as done only after it is saved on the
computer"; "the queue survives a restart or power cut"; it uploads in order; a change uploaded twice is recorded once.

## What exists, and what does not

| Piece | State |
|---|---|
| `POST /api/v1/sync/upload` (AHMS-157) | Built, merged. Ordered per device by `seq`, idempotent, at most 100 changes a batch |
| A change type to upload | One: `patient.register` (AHMS-49). Enough for the sample |
| Temporary numbers (AHMS-25) | Built; needs a `CounterStore` that survives a restart |
| Device registry (AHMS-155) | API only. **No screen registers a computer or stores its credential**, and the API is off outside `local` and `test` |
| Offline sign-in | Not built. `auth.md` leaves it to this issue. Today an idle lock while offline cannot be opened |
| Opening the app offline | Not possible: no Service Worker. No Jira issue covers it |

## Server behaviour that shapes the design

1. **A change is credited to whoever uploads it.** `SyncUploadService` checks the permission of, and audits, the signed-in user. There is no
   "entered by" field. On a shared computer, sending A's entry under B's session would put B's name on A's work, and if B lacks the
   permission the server answers `REJECTED FORBIDDEN`, which is final.
2. **`seq` must have no gaps**, so an entry that cannot be sent blocks every later one from that computer.
3. **`SEQUENCE_ALREADY_USED` and `IDEMPOTENCY_KEY_REUSED` are answers, not records.** They mean this computer's store and the server
   disagree (a copied or restored profile). Treating them as a refusal would lose the entry.
4. **The device credential is not checked.** Upload trusts the short name in the body, and has no field for the credential.
5. **Uploading counts as contact** and keeps a session alive, so it must stop while the screen is locked (`auth.md`, "Screens that poll").
6. **Disabling a user ends their sessions** (AHMS-137): the next refresh or request gets `401`.

## Design

All in `frontend/src/core/offline/`. Browser APIs only (IndexedDB, Web Crypto, Web Locks); no runtime dependency. Web Crypto and Service
Workers need HTTPS or `localhost`.

### Database `ahms-offline`, version 1

| Store | Key | Readable without a key | Encrypted |
|---|---|---|---|
| `device` | `this` | short name, department, ward-main flag, last `seq` | device credential |
| `vaults` | user id | username, key id, key settings (salt, iterations), retired keys | the user's data key; their display name, roles, permissions, idle time |
| `outbox` | `seq` | idempotency key, author's user id, status, result code | entity, change type, payload, `created_at`, event time, result id |
| `records` | user id, entity, id | those three (record ids, never names or phones) | the record |
| `counters` | document type | the count | nothing |

- Every write uses `durability: 'strict'` and is reported as done only on the transaction's `complete` event.
- Encryption finishes **before** the transaction opens, because IndexedDB closes a transaction that waits for anything else.
- `records` is a plain get/put/list/remove. Filling it from the server is AHMS-256.

### Keys

- Each user has a random 256-bit AES-GCM **data key**, stored only wrapped by a key derived from their password: PBKDF2-SHA-256, 600,000
  rounds, 16-byte salt. The rounds are stored with each vault, so they can be raised later. In use the data key is non-extractable.
- Every record gets a fresh 12-byte IV, and its store, key and format version as additional data, so rows cannot be swapped.
- The data key is dropped from memory at lock and sign-out. The password is never kept.
- **Differs from ADR-0002 2(b)**, which proposed one data key per computer, wrapped for each user. That cannot work without the server: when B first
  signs in, A's key is not in memory, so nothing can wrap it for B. With a key per user, B also cannot read patients cached under
  A's grants, and AHMS-256 already keeps its cursor per user. The cost is a copy of the data window per user.
- **What it protects:** a copied profile or disk, up to the strength of the password, which can be guessed offline without a lockout. It does
  not protect an unlocked screen or a computer with malware.
- The device credential has no password to sit behind, so it is encrypted with a non-extractable key in the same profile. That
  is weak (ADR-0002 says so), which is acceptable only because the server does not use the credential yet.

### Opening and closing the vault

| Event | What happens |
|---|---|
| Sign-in online | The server decides. Then the vault opens with the same password, or is created on first use |
| Sign-in or unlock with **no answer** (network error or 5xx) | The password is checked by opening the vault. Success gives an offline session with the cached permissions |
| Sign-in or unlock answered **401** | Refused. **Never** falls back to the vault. The queue is kept |
| Page reload on a registered computer | The screen comes back locked: the key is gone from memory and only the password brings it back |
| Connection returns during an offline session | Once the server answers a probe, the screen locks (open work stays) and the password starts a server session |
| Password was changed elsewhere | The vault does not open. The user is asked for the previous password once and the key is re-wrapped |
| Previous password forgotten | With nothing waiting, a new vault is made; the old wrapped key is kept in it, so refused entries can still be recovered. With entries waiting, they are **kept but unreadable**, and the screen says so |
| 401 on refresh or upload, disabled user | Uploading stops, the user is signed out as today, and every entry stays `PENDING` |

A user must have signed in online once on that computer. There is no limit on how long offline sign-in works (Q3: no time limit), so a user
disabled meanwhile can still open their own cached data offline; nothing they enter is accepted by the server.

### Outbox

- Entry: `seq`, idempotency key (`crypto.randomUUID()`), author, entity, type, payload, `created_at`, event time, status.
- `seq` is taken and the entry written in **one** transaction, so there are no gaps or repeats, also across tabs.
- Status: `PENDING` → `UPLOADED` or `REJECTED`. "Uploading" is only in memory: after a crash the entry is still `PENDING` and the server
  recognises a repeat. The payload is stored as text and never changed, because the server compares its hash.
- `UPLOADED` drops the payload. `REJECTED` keeps payload and code for the clash screen (AHMS-28).
- After an applied entry that carried a temporary number, exact matches in the author's `records` are swapped in the same transaction.
  Waiting entries are not touched; the server swaps those.

### Uploader

Runs when signed in with a server session, unlocked and online: after each save, on `online`, after unlock, and on a retry timer (5 s, doubling to
5 min). A Web Lock allows one uploader per computer. It takes the oldest `PENDING` entries, 25 at a time ("small parts"), and **stops at the
first one by another user**. The access token is used only if it still belongs to that author.

| Answer | Action |
|---|---|
| `APPLIED`, also `replayed` | `UPLOADED` |
| `REJECTED` with any other code | `REJECTED`, go on |
| `REJECTED` `SEQUENCE_ALREADY_USED` or `IDEMPOTENCY_KEY_REUSED`; `SEQUENCE_GAP`; HTTP 400 | Stop, "needs attention", entries stay `PENDING` |
| `ERROR`, `EARLIER_CHANGE_STOPPED`, HTTP 5xx, no answer | Stay `PENDING`, retry later |
| HTTP 401 | Refresh once (the HTTP client does this), otherwise stop until the author signs in |
| HTTP 403 | Computer not registered or revoked: stop, "needs attention" |

State for AHMS-31 to show: `idle`, `uploading`, `waiting for <user>`, `needs attention`, the number waiting and the last upload time.

### `useOfflineAction()`

A screen declares one action and gets `allowed`, `blockedReason`, `busy` and `run(payload)`.

| Mode | Online | Offline |
|---|---|---|
| `OFFLINE_OK` | Outbox, uploaded at once | Outbox |
| `WARD_MAIN_ONLY`, on the ward main computer | Outbox | Outbox |
| `WARD_MAIN_ONLY`, elsewhere | Direct call, never queued | Blocked |
| `NEEDS_CONNECTION` | Direct call | Blocked |

- `run` gives `{ saved: true, entryId }` once the entry is on disk, or the direct call's result. A second click while busy does nothing.
- `blockedReason`: `NEEDS_CONNECTION`, `WARD_MAIN_ONLY`, `COMPUTER_NOT_SET_UP` or `STORE_LOCKED`, each with text in three languages.
- **Reading of "every mutating API call becomes an outbox entry":** every call of an action that may run offline. Settings, roles, users and
  refunds need the server (Q3) and stay direct. Existing screens keep their calls until their own issue moves them.

### Screens

- **Set up this computer**, `/admin/this-computer`, `settings.edit`, needs a connection: short name, department, ward main. Calls
  `POST /api/v1/devices`, stores the result, asks for persistent storage and warns if refused. Also shows what is set up.
- **Offline sample**, `/dev/offline-sample`, only on the dev server, in tests and in the kill test's build: a quick `patient.register` with a temporary number, and its entry's status.
- The sign-in page and lock overlay gain the offline path and the "previous password" question.

### Opening the app offline

A small hand-written Service Worker. The build gives it the list of files (`.eot`, `.ttf` and `.woff` left out: woff2 covers the supported browsers).
It answers page loads and those files from its cache and **never touches `/api`**. A new version takes over only when all AHMS tabs are
closed, so work is never swapped mid-way. A web manifest makes the app installable, with a plain icon until the hospital's logo is supplied.

## Out of scope

| Left out | Where |
|---|---|
| Header pill, sync status page, blocks on existing screens, 4 h warning | AHMS-31 |
| Registration wizard through the outbox | AHMS-250 |
| Pulling, `reset`, window, offline search | AHMS-256 |
| Clash and refused-entry review | AHMS-28 |
| Server-side lock | AHMS-257 |
| Full-stack acceptance test; tests on hospital computers | AHMS-42, AHMS-33 |
| Any backend change, including attribution and the credential check | New issue, decision 1 |

## Proof already run

Throwaway script, not in the repository, 2026-12-29, Chrome 159 headless on macOS: encrypted entries were written without pause, Chrome was killed
with SIGKILL and restarted on the same profile. Three runs, three passes: all acknowledged entries (3,432, 6,556 and 6,602) were back, in order and
readable, a wrong password was refused, and no profile file held the plain test text. Opening the vault took about 40 ms. This closes
ADR-0002's "hard kill of the browser" on a developer machine. **Still unproven:** a power cut, an installed PWA and a hospital computer.

## Known limits and risks

- Clearing browser data deletes waiting entries. Persistent storage lowers the risk but cannot stop a person. The app cannot tell afterwards, because its own
  marker is deleted too, so ADR-0002's "warn if the store was cleared" is not built. The computer shows as not set up and
  must be registered under a **new** name (names are never reused).
- If the server is restored from a backup it expects numbers this computer already dropped. The uploader stops with "needs attention".
- A computer whose clock is more than 5 minutes fast gets `REJECTED INVALID_TIME`, which is final. The entry is kept for AHMS-28.
- An entry the server always fails on (`ERROR`) blocks the queue behind it, by AHMS-157's design.

## Decisions for the user

1. **Who may upload whose work on a shared computer.** *Recommended:* build "only the author's own session uploads their entries, in order" now, and
   create a backend issue, finished **before any real screen queues work (AHMS-250)**: the upload names who entered each change, the server
   checks that person's permission, and the device credential is checked. Until then one person's waiting entry holds up that computer,
   and **a disabled user's entry holds it up until they are re-enabled**. Alternative: do that issue first.
2. **One data key per user, not per computer** (changes ADR-0002 2(b)). *Recommended:* yes. The alternative needs a server-held key.
3. **Forgotten password with entries waiting.** *Recommended:* accept for now that they cannot be read, and add recovery (a server-held copy of the key) to
   the issue in 1. That is a security decision of its own.
4. **Offline sign-in and the Service Worker are part of this issue**, as a second PR. *Recommended:* yes; without them a computer restarted offline
   cannot open the app. The issue's 4-day estimate did not count them.
5. **A reload asks for the password** on registered computers. *Recommended:* yes; the alternative leaves the key on disk.
6. **`fake-indexeddb` as a development dependency** (tests only, exact version pinned when added). *Recommended:* yes. jsdom has no IndexedDB, so without it the
   store, outbox and uploader can only be tested in the slower Chrome test, or against a hand-written stand-in that proves less.
7. **Turning on the device API outside `local` and `test`**, needed before any deployed computer can be set up. *Recommended:* yes, as a
   deployment setting, once decision 1's issue is done.

No other dependency is wanted. Considered and not needed: `idb` (a small helper replaces it), `vite-plugin-pwa` or Workbox (about 60 lines
instead), Playwright (Node's built-in test runner drives Chrome directly, as the proof did).
