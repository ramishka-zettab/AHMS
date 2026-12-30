# AHMS-277: cancel doctor leave

Jira AHMS-277 (follow-up to AHMS-93).

- `V040` adds nullable `opd.leave.cancelled_at`. The row is kept; who cancelled is in the audit log (`LEAVE_CANCELLED`).
- `DELETE /api/v1/opd/leave/{id}` (`appointment.manage`): 204, also when already cancelled; 404 unknown; 400 when the leave
  has ended.
- Every read of leave skips cancelled rows: schedule week, slots, appointment calendar and booking, walk-in online and offline.
- Screen: "Cancel leave" on each upcoming entry, confirmed by a second button.
- Out of scope: editing, restoring.

Steps: 1. API and queries → verify: `ScheduleIT`. 2. Screen → verify: `SchedulesPage.test.ts`. 3. Docs, CHANGELOG, browser check.
