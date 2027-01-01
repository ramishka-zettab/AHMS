# M11 · Inpatient

- **Jira epic:** M11 · Inpatient
- **Built so far:** AHMS-73 (tables), AHMS-74 (ward setup), AHMS-79 (bed board)

## Purpose
The hospital's wards, rooms and beds, and who is in them. Admission (AHMS-82) and transfer (AHMS-91) build on it.

## Screens
**Wards, rooms and beds** (`/admin/wards`, admin): add and change wards, rooms and beds, take them out of use, block and
unblock a bed with a reason.

**Bed board** (`/beds`, reception, doctor, nurse): every bed by ward with its state in words, the patient and "Day 3 of 14";
how many beds are occupied, free (paying and non-paying) and being cleaned. Asks the server again every few seconds.

## API group
`/api/v1/ipd`: [wards, rooms, beds and the bed board](../api/beds.md).

## Entities
Schema `ipd`, `V048` and `V061` ([database](../database.md#ipd-inpatient)).

## Rules
- A paying room has one bed and is called by its room number. A non-paying ward is for one sex and has shared rooms.
- Names and numbers are unique whatever their case: ward code and name, room in its ward, bed in its room. A ward's code and
  kind never change.
- A bed is occupied exactly while it has a patient. When the patient leaves it goes to cleaning, until someone marks it
  cleaned. A bed that is blocked or being cleaned takes no patient (**proposed**); a reserved one does.
- Reserving, blocking and unblocking need a reason, kept in the history. Reasons must not name a patient or illness; the
  screen says so.
- Occupied % is the occupied beds of all beds in use, blocked ones included (**proposed**).

## Settings used
None. Room rates are on the price list ([M12](M12-billing.md)).

## Offline mode
- Ward setup needs a connection.
- The board is kept on every set-up computer and shown as last received, with a warning.
- Only the **main computer of a ward** changes that ward's beds without a connection (Q30): the computer registered as ward
  main whose department is the ward's **code** ([set-up](sync-device.md#screens)). It saves its changes first and sends them, also
  while connected, so their order is kept. The server refuses them from any other computer.
- If the bed was changed on another computer meanwhile, the change is refused. The bed board then tells the person who made it
  which bed, what was tried and why, until they press **I have seen this**; only they see it, on that computer. The entry
  itself stays on the Sync screen.

## Charges emitted
None yet.

## Permissions
`settings.edit` (setup), `bed.allocate` (board), full `admission.create` (every ward). See
[data scope](../security/data-scope.md#bed-board-ahms-79). A nurse sees nothing until an admin assigns a ward; that has an
[API](../api/ward-assignment.md) but no screen yet.

## Open decisions
- Does a doctor see every ward's beds? Built as yes, proposed.
- May a bed still being cleaned be given to a patient in an emergency? Built as no; mark it cleaned first.
