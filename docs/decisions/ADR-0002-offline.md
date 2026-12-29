# ADR-0002: Offline technology for the desktop PCs

- **Status:** Proposed (not approved). Needs review by M2 and M1 and approval by the team lead.
- **Jira:** AHMS-98 (builds on it: AHMS-155 device registry, AHMS-156 local store and outbox, AHMS-157 upload API)
- **Date:** 2026-12-19
- **Approver:** team lead (pending)

## Context

- Q1 (answered): cloud server; every computer keeps working offline and uploads when the connection returns.
- Q3 (standard default, **not approved by the hospital**): all daily work continues offline; refund approval, settings, users and roles and hospital-wide reports need the internet. No time limit; warning after 4 h without upload, admin alert after 24 h. Each computer keeps admitted patients, patients seen in the last 12 months and today's appointments. Upload in small parts that resume after a drop.
- Q4 (answered): at least one computer per department (reception, each doctor room, pharmacy, cashier, ward station, Store 1, Store 2, admin), each registered with a short name; lock after 15 minutes idle.
- Per the AHMS-98 description, offline is the biggest risk and the technology is not yet chosen. The frontend is already a Vue 3 + Vite web app (ADR-0001).
- **Not read:** none of the four requirement artifacts (system plan, prototype plan, v10, v9) was read in this run, so this ADR uses the Jira issues, the hospital questions register and the repository only. The system plan's Offline section is the one to check against it at review.

## Options

| Option | Reason | Risk |
|---|---|---|
| **A. Installed PWA**: Service Worker + IndexedDB, records encrypted with Web Crypto (AES-GCM) | Same code as the web app; no installer or separate release; an update is a normal deploy; installs from Edge or Chrome | Keys live in the browser profile (see Key handling); storage is the browser's, which the user or an admin can clear; browser support must be pinned |
| B. Tauri + SQLite (SQLCipher) | Real database file, OS key store for the key, full control of the process | A second build and release pipeline, a Rust toolchain, an installer and an updater to run on every PC; printing and the Vue app must be wired to the shell |
| C. Electron + SQLite (SQLCipher) | Same as B with a JavaScript toolchain | As B, plus a bundled browser (about 100+ MB) that must be patched on every PC |

## Scoring

Scale 1 (poor) to 5 (good). **Scores are our judgement from the options' known properties; only the PWA's storage and encryption were tried (see Proof).** Tauri and Electron were not built.

| Criterion | A. PWA | B. Tauri | C. Electron |
|---|---|---|---|
| Encryption at rest | 3 (needs a passphrase-wrapped key to be strong) | 5 (SQLCipher, key in the OS store) | 5 (same) |
| Queue durability through restart and power cut | 4 (page reload proven; browser restart, hard kill and power cut not tested; IndexedDB transactions are atomic) | 5 (SQLite WAL is well proven) | 5 |
| Updates | 5 (deploy and reload) | 3 (updater to build and sign) | 3 |
| Printing | 4 (browser print, as the web app) | 3 (needs shell print support; PDFs are server-side, ADR-0003) | 4 |
| Installation on hospital PCs | 4 (install from the browser, no admin) | 3 (installer, signing) | 3 |
| Maintenance cost | 5 (one codebase) | 2 | 2 |
| **Total (of 30)** | **25** | **21** | **22** |

## Proof

Throwaway page, not merged, run on 2026-12-19 in Chromium on localhost (the built-in browser of the desktop app). It created a non-extractable AES-GCM key, stored the key and three encrypted outbox rows in IndexedDB (transactions with `durability: "strict"`), then reloaded the page.

| Check | Result |
|---|---|
| Key is non-extractable | `extractable=false`; `exportKey` refused (`InvalidAccessError`) |
| Rows survive a reload, in order | 3 of 3 rows, decrypted in sequence order |
| Stored rows are not plaintext | the ciphertext did not contain the test strings |
| Browser storage quota | about 3.4 GB in the desktop app's built-in Chromium, **not a hospital PC**; Chromium sets the quota from free disk, so a department PC will differ |
| Persistent storage granted | `false`: the browser may evict data under storage pressure unless the PWA is installed or the grant is given |

**Since (AHMS-156, 2026-12-29):** encrypted entries survived a SIGKILL of headless Chrome on a developer machine, checked by `npm run test:offline`.
The same test restarts the browser with no web server: the app opens from the Service Worker, the user signs in from the local store, and the
entries upload after reconnecting. Headless Chrome reports no installability errors. Offline sign-in needs no separate cached verifier (item 2): the
password is checked by unwrapping the data key.

**Not proven:** a power cut; an installed PWA on a hospital PC; upload on reconnect (needs AHMS-157); Tauri or Electron at all; the size of the Q3 window.

## Decision (proposed)

1. **Installed PWA (option A)** on Edge or Chrome, with a Service Worker for the app shell and IndexedDB for data.
2. **Key handling:** records are encrypted with a random 256-bit data key. The data key is generated extractable only so it can be wrapped, stored only wrapped (AES-KW or AES-GCM) by a key derived from the signed-in user's secret with PBKDF2, and imported as non-extractable while in use, so the stored data cannot be read without that secret. A non-extractable key kept next to the data protects only against copying the ciphertext, not against someone with the whole browser profile, so it is not enough on its own. AHMS-156 must verify "the data file is unreadable without the key" against this design. Offline sign-in then needs a cached verifier, to be designed with AHMS-123.
   - **Open, for AHMS-156 and AHMS-123:** (a) the Service Worker has no key while the PC is locked (Q4: 15 minutes idle), so by default queued entries upload only while someone is signed in, and the screen warns when entries are waiting (Q3: warning after 4 h, admin alert after 24 h); (b) a department PC has several users: **decided for AHMS-156 (2026-12-29): one data key per user**, not one per device, because a device key cannot be wrapped for a second user without the server or the first user present. A user cannot read another's local data, and each caches their own copy; (c) if a user forgets or changes the secret, the key is re-wrapped on change, and a forgotten secret needs an admin recovery path (another user's wrapping or an admin wrapping), otherwise pending entries are lost; (d) offline search over encrypted records (name, phone, PID or TMP number): decide between decrypting into memory after unlock and an encrypted blind index, and measure it with the Q3 volumes; a plaintext search index would defeat the encryption.
3. **Device identity:** the device short name (REC1, PH1) and a device id issued by the device registry (AHMS-155) are kept in the store; the data key and the outbox are per device, and the key is wrapped per user. A copied or restored browser profile would duplicate a device id, so the registry (AHMS-155) should reject two active sessions for the same device id.
4. **Outbox:** each mutating call is one entry with a UUID idempotency key, entity, payload, created time and status, sent in order; the server (AHMS-157) ignores a repeated key.
5. **Persistence:** the app asks for persistent storage at install and shows a warning if it is refused; a startup check warns if the store was cleared while entries were pending. **The cleared-store warning is not built (AHMS-156):** clearing browser data also removes the marker it would need.
6. **Q3 window:** each record costs its JSON size plus 28 bytes of encryption overhead (12-byte IV, 16-byte tag). Estimate, with **assumed** inputs because the hospital's volumes are unknown: size = (admitted + patients seen in 12 months + today's appointments) x average record size x 3 (the patient record plus its notes, prescriptions and charges, and index overhead). Taking 20,000 to 100,000 patients and 5 KB to 20 KB per patient record (the record alone, not its notes, prescriptions and charges, which the x3 covers) gives about 0.3 GB to 6 GB at the low and high ends, against a quota of about 3.4 GB seen in the sandbox browser. The high end may not fit, depending on the PC's disk, and load time was not measured, so the window must be sized with real volumes and `navigator.storage.estimate()` checked on a real department PC. The figures are assumptions, not measurements; AHMS-161 (the Q3 decision) must supply the volumes, and the load time must be measured on a real PC then.

## Reconsider if

- The pilot shows the browser clearing the store, or a power cut loses a queued entry: move to option B.
- The hospital needs a hardware device (card reader, local printer driver) that the browser cannot reach: move to option B.
- Hospital PCs cannot run a current Edge or Chrome.

## Consequences

- AHMS-155, AHMS-156 and AHMS-157 build on option A once this ADR is accepted.
- No new runtime dependency is added by this ADR; the store uses browser APIs only.
- The approver must decide: accept A, or ask for a real Tauri proof first.

## Still to verify before this ADR is Accepted

- Hard-kill and power-cut test of an installed PWA on a hospital PC.
- Offline search over encrypted records (item 2(d)).
- Q3 window size and load time with real volumes (after AHMS-161); the estimate above is assumption-based.
- The recommended passphrase-wrapped key design itself (the proof only used a non-extractable key stored beside the data).
- Review by M2 and M1; approval by the team lead.
