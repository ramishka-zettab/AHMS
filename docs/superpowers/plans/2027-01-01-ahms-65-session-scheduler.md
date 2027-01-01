# AHMS-65 · Session scheduler

Jira: https://zettabv2.atlassian.net/browse/AHMS-65. Builds on AHMS-48 (`V056`) and AHMS-61 (`V058`).

**Done when:** no clashing booking is possible, and every exit state exists.

## Decisions

| Topic | Decision | From |
|---|---|---|
| Who books | A full `treatment.plan.manage` (Doctor, Therapist) | User, 2027-01-01 |
| Start times | Only the times in `ward.therapy_slot_times`; while none is set, nothing can be booked | Jira step 1 |
| Room and therapist clash | Minutes of the therapy plus `ward.therapy_buffer` (starts at 15). Refused by the database | Jira step 2 |
| Patient clash | The minutes of the therapy, without the buffer: the buffer prepares the room and the therapist | Proposed |
| Same-sex rule | `ward.therapy_same_sex`, starts at YES. Every therapist of the session has the patient's recorded sex | Jira; Q44 default |
| Patient recorded as "other" | The rule is applied as written: only a therapist with the same entry. The admin can turn the rule off | Open, asked |
| Staff | Exactly as many therapists as the therapy needs | Plan, "therapist count" |
| Room | Of the therapy's room type | Therapy catalogue |
| Times kept with the session | Minutes and buffer are copied when it is booked, so a later setting changes new bookings only | Proposed |
| States | Scheduled → In progress, Skipped, Cancelled, No-show; In progress → Done, Partial, Skipped. The rest are final | Jira step 3, C24 |
| Starting and ending a session | AHMS-69, with the pre-checks | Jira |
| Reasons | New lists `session_cancel_reason` and `session_no_show_reason`, values proposed | Jira step 3 |
| Rooms and therapists | Two admin screens: rooms (`settings.edit`), therapists (`user.manage`, as doctor profiles) | Needed by the scheduler |
| "My sessions" | `therapy.session.record`: only sessions the signed-in therapist is on | data-scope.md |

## Steps

1. `V059`: room, buffer and therapists of a session; clash rules; state changes → verify: `TreatmentSchemaIT`.
2. Rooms and therapists → verify: `TherapyResourcesIT`.
3. Day view, booking, cancel, no-show, my sessions → verify: `TherapySessionIT`, one test per rule.
4. Screens `/therapy-schedule`, `/my-sessions`, `/admin/therapy-rooms`, `/admin/therapists` → verify: Vitest, lint, build,
   browser check.
5. Docs and `CHANGELOG.md`.
