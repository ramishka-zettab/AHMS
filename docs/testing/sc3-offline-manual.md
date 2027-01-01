# SC3 manual test: an hour without internet

AHMS-42, step 2. SC3: **work offline, reconnect, and nothing is lost or doubled.**

- **Status:** never run on hospital computers (AHMS-33 runs it). See [Before this can be run](#before-this-can-be-run).
- **Owner:** tester from the development team, with one hospital staff member at the computers.
- **Based on:** system plan, "Try it: an hour without internet"; prototype v10, walkthrough "A morning without internet".

The plan also registers, dispenses and takes a payment while offline, and v10 shows a sync status page and the evening print. Only
patient registration, walk-in check-in, therapy sessions, bed states and paper prescription entry can be saved offline so far, so the actions here are three registrations, one walk-in, one therapy session, one bed and one prescription. Each later module adds its own action
(see [Adding a module](#adding-a-module)).

**Not covered:** this run does not force a change to be sent twice (a reply lost during upload), because a tester cannot time that
reliably. The automated scenario does: [`sc3.test.mjs`](../../frontend/offline-e2e/sc3.test.mjs) (`npm run test:sc3`, run in CI) drops
the first reply and checks that the server still holds each patient once.

## Before this can be run

| Needed | Why | Tracked in |
|---|---|---|
| A test server with a **new, empty test** database, reached over HTTPS | The browser only offers encryption and offline support over HTTPS. Patients left by an earlier run would break the "exactly one" check | No issue found yet |
| The idle lock (`security.idle_timeout`) at 15 minutes, its default, or at least under 20 | Step 10 waits 20 minutes for the lock | Check in the settings screen |
| Device registration switched on for the test server | It is off outside the `local` and `test` profiles | Turning it on is a deployment decision; the credential check is in (AHMS-260) |

## Rules

- **Invented patients only.** Never type a real person's name or number.
- Use a browser profile kept for this test. **Never clear its browsing data** while entries are waiting: that deletes them.
- Keep the computer's clock correct. An entry from a computer more than 5 minutes fast is refused for good.
- Each computer gets a name that has never been used. A name cannot be used twice, so use a new one for every fresh set-up.

## You need

- Two computers of the type the hospital uses, on the hospital's own internet line. Call them A and B.
- A supported browser (Edge or Chrome).
- The server's first administrator, for the set-up.
- One **Receptionist** user per computer, made below. The same person signs in on that computer for the whole test.
- A third device that stays online (a laptop or tablet on mobile data is enough) to make the users and check the server.
- A way to cut the internet at the router, so both computers lose it together.

## Set-up (online)

First, make the test users on the third device: sign in as the admin, open `/admin/users` and add one user per computer with the
Receptionist role and an invented email address. That address is the sign-in name. Open each one-time link soon (it lasts 30 minutes
by default) and set a password.

**Before any computer signs in**, set up one doctor for the [walk-in check-in](#walk-in-check-in): as the admin, add one more user with
the Doctor role and an invented email address (`/admin/users`; no password is needed) and give that user a doctor profile
(`/admin/doctors`); then, signed in as one of the Receptionist users (the admin cannot open this screen), add a session covering
the test's hours today (`/schedules`). A computer fetches the doctors at sign-in, so one added later is missing offline.

Then do steps 1 to 3 on each computer.

1. Sign in as the admin and open `/admin/this-computer`. Enter a short name (for example `TSTA1`, `TSTB1`) and the department. Press **Set up**.
   → verify: "This computer is set up as …". Record any warning that the browser may delete saved work.
2. Sign out, then sign in as the test user. This first online sign-in is what lets the user sign in offline later.
   → verify: the home screen appears.
3. Open **Register patient** from the menu and look through the first step, then leave the tab open.
   → verify: the gender list offers its choices and no warning is shown above the form.

## The test

Write every number you see into the [results log](#results-log). Name the patients `Test A1`, `Test A2`, `Test A3`, `Test A4` (and `B1`
to `B4` on computer B). Give each an invented mobile number of **exactly 10 digits, no spaces or dashes**, all different. Offline the
server cannot check what is typed, and an entry it later refuses cannot be corrected. Move between screens with the menu; do not reload.

4. Cut the internet at the router. Note the time. It stays off for **at least 60 minutes**.
   → verify: a page on an outside website does not load on either computer.
5. On each computer register three patients (1, 2 and 3) with **Register patient**, pressing **Register another** between them.
   → verify: each shows "Saved on this computer" with a temporary number like `TMP-TSTA1-0001`, and the header shows 3 waiting at the end.
6. On computer A, check the three temporary numbers are written down. Then end the browser from Task Manager (**End task** on every browser process). On computer B, shut
   the computer down by holding the power button.
7. Start both again, still offline, and open the app.
   → verify: the sign-in page opens with no internet. (The browser keeps the app from the set-up, so its data must not be cleared.)
8. Sign in as the same test user.
   → verify: the header still shows 3 waiting.
9. Register one more patient (4) on each.
   → verify: the gender and city lists still offer their choices, the temporary number is the next one (`…-0004`), and the header shows 4
   waiting. No number is used twice.
10. Leave one computer idle for 20 minutes.
    → verify: the lock screen appears. Unlock it, still offline: it unlocks and the header still shows 4 waiting.
    Then, on computer A only, do the [walk-in check-in](#walk-in-check-in), steps W1 and W2.
11. After at least 60 minutes offline, restore the internet. A screen that is not already locked locks by itself once the app reaches the server
    again, normally within a minute. Either way, type the password: this starts a server session, and nothing uploads before it.
    → verify: within 10 minutes the header reads "Online", with no waiting count and no "Upload needs attention", without anyone
    re-typing an entry. Note how long it took. An entry still
    waiting after 10 minutes is a fail. A refused entry no longer counts as waiting; step 12 catches it as a missing patient.

## Walk-in check-in

A new patient checked in without a connection (AHMS-100), on computer A, after step 10 and while still offline.

- **W1.** On **Walk-in check-in** press **Quick register** and register `Test W1` with a mobile number not used elsewhere.
  → verify: the new patient is chosen, with a temporary number.
- **W2.** Choose the doctor and press **Issue token**.
  → verify: a token like `W-TSTA1-001` and "Saved on this computer. It reaches the doctor queue when it is sent." Write the token in
  the [results log](#results-log). The header now shows 6 waiting.

## Therapy session

A session recorded without a connection (AHMS-69), on computer B, after step 10 and while still offline.

Before the test, online, as the admin: one user with the Therapist role and a therapist profile (`/admin/therapists`), a
therapy that does not use heat, a room of its type, a price for both the therapy and a package, `limits.package_validity` and
`ward.therapy_slot_times`. As a Receptionist: register `Test S1`, check them in and sell the package. As the therapist: type a
plan that uses the package and book one session **for the day of the test**. Then sign in once as the therapist on computer B,
open **My sessions**, and sign out. Signing in as the therapist does not touch the other user's waiting entries.

- **S1.** As the therapist open **My sessions**, press **Start**, tick every check, type a blood pressure and save.
  → verify: "Saved on this computer", and the session says "Waiting to be sent".
- **S2.** Press **End session**, keep **Done**, and save. Sign out and sign in as the Receptionist user for step 11.
  → verify: the session has no button any more.

## Bed board

A bed changed without a connection (AHMS-79). It needs its own computer, C, because a ward's main computer is set up with the
ward's code. It can be run on its own.

Before the test, online, as the admin: two paying wards with one room each (`/admin/wards`), codes `TSTW1` and `TSTW2`, and a
user with the Nurse role assigned to both (`POST /api/v1/admin/users/{userId}/wards`; there is no screen for it yet). On
computer C open `/admin/this-computer`, enter a new short name, department `TSTW1`, and tick **Ward main computer**. Sign in
there once as the nurse and open **Beds and wards**.

- **B1.** Cut the internet. On **Beds and wards** reserve the bed of `TSTW1` with a reason, make it free, then block it.
  → verify: the bed says "Blocked" and "Waiting to be sent". The bed of `TSTW2` has no **Change** button.
- **B2.** Restore the internet and wait for the header to show nothing waiting.
  → verify: on the third device, as the nurse, the bed is blocked with the reason typed, **Beds and wards** on computer C
  shows no "server refused" notice, and `/sync` there shows no refused entry.

## Paper prescription

A paper prescription typed without a connection (AHMS-116). **Before step 4**, make one more user with the Pharmacist
role, add one invented medicine (`/pharmacy/medicines`; its form is added under Reference data), and on computer A sign
in once as the pharmacist, open **Prescriptions** and sign out. Do this after the walk-in of a patient of today is on the
server: a computer only offers the visits it fetched.

- **P1.** After W2, still offline, sign in as the pharmacist on computer A and open **Prescriptions**. Type the PID of a
  patient checked in today, choose the doctor, type an unused paper number and one line, tick "Checked every line against
  the paper" and press **Save prescription**.
  → verify: a number like `RX-TSTA1-0001` and "Saved on this computer". Write it in the [results log](#results-log).
- **P2.** After step 11, on the pharmacist's screen under **Ready to dispense**.
  → verify: the prescription is listed **exactly once**, with a permanent `RX-` number, the P1 number beside it, the paper
  number and the right patient. (Sign in as the pharmacist on computer A so that it uploads.)

## A stuck entry (AHMS-273)

Run this after the pass above, on computer A, with the server's `OFFLINE_RECOVERY_KEY` set and `offline.admin_alert` at its
lowest, 1 hour. It needs a second Receptionist user who has not typed the entries, and the admin on the third device.

- **R1.** As the first test user, cut the internet, register `Test R1`, and close the browser without restoring it.
- **R2.** At least one hour later restore the internet and sign in as the second user.
  → verify: on `/sync` the entry says "Sent for approval". `/patients` finds no `Test R1`.
- **R3.** As the admin open `/sync/clashes`, **Waiting for approval**, open the entry and approve it.
  → verify: `/patients` finds exactly one `Test R1`.
- **R4.** As the second user press nothing else; reload and type the password. Then sign out and sign in as the first user.
  → verify: the entry is gone from `/sync`, and `/patients` still finds exactly one `Test R1`.

## Check the server

Do this from the device that stayed online. For steps 12 and 13, sign in as one of the Receptionist users. **Not the admin:** the admin's
limited patient access shows no patients, which would look like lost work.

12. Open `/patients` and search for each of the eight names, then for each mobile number.
    → verify: each search finds **exactly one** patient, with a permanent number (`PID` followed by digits), and the details typed.
13. Compare the eight permanent numbers.
    → verify: all different.
14. On each computer, reload the page and type the password.
    → verify: nothing is uploaded a second time: step 12 still finds one patient for each name.
15. Sign in as the admin and open `/sync/clashes` ("Clashes to review").
    → verify: no open clash from this run.
16. Still as the admin, open `/sync`.
    → verify: both computers are listed as active, with a last upload after the time the internet came back.

- **W3.** Sign in again as a Receptionist on the third device (the admin has no queue), open **Queue** and search `/patients` for `Test W1`.
  → verify: the doctor's queue holds the W2 token **exactly once**, for `Test W1`, and the search finds **exactly one** `Test W1` with a
  permanent number.

- **S3.** After step 11, sign in as the therapist on computer B, so their entries are sent. On the third device, as the
  therapist, open **Therapy schedule**, and as a Receptionist open **Patient packages** for `Test S1`.
  → verify: the session is there once and done; the package shows **exactly one** session used.

## Pass or fail

**Pass:** on both computers, all eight patients are on the server exactly once, each with its own permanent number; `Test W1` is there
once with the W2 token once in the doctor's queue (W3); the therapy session is done and used the package once (S3); the bed is blocked with its reason (B2); the prescription is listed once (P2); and no entry was lost, typed again, refused or left waiting.

Anything else is a **fail**. So is a result nobody wrote down.

## If it goes wrong

- Do not clear browsing data, delete the profile or set the computer up again: waiting entries would be lost.
- Take a photo of the list and of any message, note the time, and leave the computer as it is for a developer.
- A refused entry: record it. It is a fail even if the entry is later fixed by hand.
- The header does not say why an entry is still waiting (for example a revoked computer). A developer has to look.

## Results log

Copy this block for each run. Keep the filled copy in this folder as `sc3-results-YYYY-MM-DD.md`, with no real patient data.

| Field | Computer A | Computer B |
|---|---|---|
| Date, tester | | |
| Computer make and Windows version | | |
| Browser and version | | |
| Short name | | |
| Persistent storage warning shown (yes/no) | | |
| Internet off / back (times) | | |
| How the client was ended | Task Manager | power button |
| Temporary numbers before the restart | | |
| Temporary numbers after the restart | | |
| Fourth temporary number | | |
| Upload time after reconnect | | |
| Permanent numbers (1 to 4) | | |
| Walk-in token (W2), and found in the queue (W3) | | not run |
| Therapy session done, package sessions used (S3) | not run | |
| Bed blocked with its reason, nothing refused (B2) | not run | |
| Prescription number (P1), and listed once (P2) | | not run |
| Result (pass/fail) and notes | | |

## After

Add the result to AHMS-42. A fail gets its own Jira issue. Set the test computers' registrations aside: their names are not reused, and an
administrator can revoke them.

## Adding a module

A module that works offline adds one action to steps 5 and 9 and one server check after step 12, so the same run covers it:

| Module | Offline action | Server check |
|---|---|---|
| Patient | Register a patient | One patient, permanent number |
| OPD | Quick-register a walk-in and issue a token ([above](#walk-in-check-in)) | One patient; the token once in the doctor's queue |
| Treatment | Start and end a therapy session ([above](#therapy-session)) | The session done; the package used once |
| Inpatient | Reserve, free and block a bed on the ward's main computer ([above](#bed-board)) | The bed in its last state, nothing refused |
| Pharmacy | Type a paper prescription ([above](#paper-prescription)); dispensing when it is built | One prescription; stock reduced once |
| Cashier | Take a payment | One receipt; amount counted once |

The Patient, OPD, Treatment, Inpatient and prescription entry actions are written. They can run once the items in [Before this can be run](#before-this-can-be-run) are in place. The others are
the plan's intent and are written when their screens exist.
