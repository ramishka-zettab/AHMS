# Data scope by role

Source: the system plan, "Data scope" (AHMS-118). A role's permissions say what it may do. Its data scope says whose and which data it may see. Limited grants in [rbac-permissions.md](rbac-permissions.md) are narrowed by these rows. How it is enforced is in [How it is enforced](#how-it-is-enforced).

Review status: the team lead review of this table is pending.

| Role | Can see | Cannot see |
|---|---|---|
| Admin | Everything. Store data is read-only unless the user also has a store role | Nothing is hidden, and every view is logged |
| Reception | Demographics, patient documents, appointments, visits, bed availability | Clinical notes, prescriptions, stock |
| Doctor | Full patient history: visits, prescriptions as typed, dispensing, admissions, allergies | Stock and store data, payments |
| Nurse | Admitted patients in their own ward: orders, MAR, vitals, rounds | Other wards (unless the patient is transferred), stock values |
| Therapist | Own assigned sessions and those patients' therapy records | Other clinical notes, money |
| Pharmacist | Prescriptions, allergies, counter stock, own transfer requests | Store 1 and Store 2 stock (no default; admin decides per role, Q15), consultation notes |
| Head Office store keeper | Store 1 items, batches, ledger, counts, transfers in and out of Store 1 | Store 2, patients, prescriptions, money |
| Manufacturing store keeper | Store 2 raw materials, lots, quality checks, recipes, production, finished lots, its transfers | Store 1, patients, prescriptions, money |
| Cashier | Charges, invoices, payments, advances | Clinical notes, stock |

Hospital question Q15 (may the pharmacist see store stock) is answered "set by permissions: admin decides per role". So the Pharmacist default stays as above and admin can change it.

Per-user store scope is stored in `core.user_store_scope` (user, location code, level NONE, VIEW or FULL). A role can carry store access too
(`core.role_store_scope`, AHMS-141); a user's level is the higher of the two. By default Admin has VIEW on both stores and each store keeper
FULL on their own. The table above is copied into `core.role` (`can_see`, `cannot_see`) by `R__core_role_scope.sql` for the role screen.

## How it is enforced

Added by AHMS-126. Two checks run on the server for every `/api` request. Hiding a menu item is not security.

1. **Permission.** Each endpoint carries `@PreAuthorize("hasPermission(null, '<key>')")`. `AhmsPermissionEvaluator` answers it from the signed-in `AhmsPrincipal`, which `PrincipalLoader` builds from the identity tables (all roles added up, a full grant beats a limited one). A user with no roles holds nothing and is refused. An architecture test (`EndpointGuardArchTest`) fails the build when an endpoint has no `@PreAuthorize` (or `@PublicEndpoint`), and `PermissionKeysExistIT` fails when a key in `@PreAuthorize` is not in `core.permission`.
2. **Data scope.** `DataScope.of(principal)` answers store, ward and own-record questions:
   - READ a store location needs level VIEW or FULL, the higher of `core.user_store_scope` and the user's roles' `core.role_store_scope`.
   - WRITE needs level FULL, the action permission, and that the permission is not limited. So an Admin, whose store grants are limited, can read store data but not change it unless a store role adds the full grant.
   - `ownRecordsOnly(key)` is true when the key is held only in the limited form (for example the therapist).
   - `requireStore` and `requireWard` throw `ScopeViolationException`.

Every endpoint and the permission it needs is also listed in `backend/src/test/resources/security/endpoint-permissions.txt` (SC23, AHMS-30). `EndpointRoleMatrixIT` fails when the list and the code differ, runs every seeded role through each guard, and checks that only `OPEN` endpoints answer without sign-in. Change the list by hand when an endpoint is added or re-guarded.

A refusal returns 403 in the standard error shape (`FORBIDDEN`, `error.http.403`); nobody signed in returns 401 (`UNAUTHORIZED`, `error.http.401`). Every refusal writes an audit row with action `ACCESS_REFUSED` and reason `MISSING_PERMISSION` or `OUTSIDE_SCOPE`.

### Patient records (AHMS-60)

Owner decision 2026-12-22: search, profile, edits and the registration duplicate preview (AHMS-253) need a full `patient.view` grant. A limited grant (Admin, Therapist, Pharmacist, Cashier by default) sees no patient until a rule is defined. This is stricter than the Admin and Pharmacist rows above. A nurse holds a full grant and is not yet narrowed to their ward (needs admissions, AHMS-73).

### Prescription entry (AHMS-116)

Owner decision 2026-12-30: with a full `prescription.enter` grant the entry screen shows the name, PID and token of **today's visits**, plus the patient with an exact PID and their latest 5 visits (audited). There is no name search, and this is not a `patient.view` grant: the Patient records rule above is unchanged. The same list of today's visits is kept on the computer for offline entry. The dispense queue, a prescription and the link to its photo need a full `pharmacy.dispense` grant; adding a photo needs `prescription.enter`. A limited grant is refused on every [prescription endpoint](../api/prescriptions.md).

### Packages of patients (AHMS-53)

With `package.sell` the packages screen shows the name and PID of every patient who bought a package, and the sale
shows the patient with an exact PID and today's visits (audited). There is no name search, and this is not a
`patient.view` grant: the Patient records rule above is unchanged. By default Reception, Cashier and Admin (limited: sees
the list, sells nothing).

### Treatment plans (AHMS-61)

With a full `treatment.plan.manage` grant (Doctor and Therapist by default) the plan screen shows the patient with an exact
PID: name, open admission, packages and treatment plans (audited). There is no name search and no money is shown. This
lets a therapist reach a plan before any session is assigned to them; it is not a `patient.view` grant.

### Therapy sessions (AHMS-65)

- **Schedule** (full `treatment.plan.manage`): name, number and therapy of every session of a day, because who books must
  see what is taken. No clinical notes, allergies or money.
- **My sessions** (`therapy.session.record`, full or limited): only sessions the signed-in user is a therapist of, filtered
  in SQL, with the patient's allergies. No therapist id is read from the request. Audited per patient.
- **Recording** (AHMS-69): the same sessions only, online and by upload; any other is a 404. Today's and tomorrow's are also
  kept, encrypted, on the computers the therapist signs in on.

### Bed board (AHMS-79)

- **Limited `bed.allocate`** (Reception): which beds of every ward are free, without patients or reasons, and no changes.
- **Full `bed.allocate`** (Nurse): the beds of the user's own wards with the patient's name, number and day, and changes of
  state there. A bed of another ward is a 404. A user without a ward sees none.
- With a full `admission.create` as well (Doctor): every ward, because who admits must find a bed. **Proposed**, not yet
  confirmed by the hospital.
- Patients shown are audited, once a day per user and patient. Admin holds no `bed.allocate` by default.

The board is also kept, encrypted, on the computers the user signs in on.

### Clinical history (AHMS-112)

`GET /api/v1/patients/{id}/history` needs a full `consultation.view` grant and a full `patient.view` grant, so by default only the Doctor reads it. Admin holds no `consultation.view` by default and is refused, although the table above says Admin sees everything; an admin can grant it. Every view is audited. See [patient-history](../api/patient-history.md).

### Doctor's own queue (AHMS-139)

`/api/v1/opd/my-queue` needs `queue.serve` and a full `patient.view` grant. The doctor is the profile of the signed-in user (`opd.doctor_profile.user_id`), resolved on the server: no doctor id is accepted from the request, so one doctor cannot read or advance another's queue. An account without a profile sees nobody. `queue.serve` does not open reception's queue (`appointment.manage`).

### Pharmacy counter stock (AHMS-133)

`/api/v1/pharmacy/stock` needs a full `inventory.view` grant (by default only the Pharmacist); a limited grant is refused. The location is fixed on the server to the pharmacy counter (`PH`), so no request can reach Store 1 or Store 2 stock. The counter has no per-user store scope: the permission is what opens it. No cost is returned. See [stock](../api/stock.md).

### View-only store access (AHMS-150)

A read of a store by a user whose level there is VIEW (by default the Admin) writes a `STORE_VIEWED` audit row with the store and a view code (`StoreViewLog`). It goes by the level, never a role name; reports are already audited as `REPORT_VIEWED`. So far: Store 1 items, batches, dashboard and counts, transfers, and count approval.

### Reports, exports and prints

Every list, search, report, export and print that reads scoped data must filter with `ScopeSql` (`storeIn` for store locations, `ownedBy` for own records). It adds bound parameters only and returns `1 = 0` when the user may see nothing, never all rows. Checking scope only in the screen is not enough.

The report framework (AHMS-146) applies this itself: a report only describes its query, and `ReportRunner` puts `ScopeSql` around it. For store reports a store counts only with the store level **and** its view key (`ScopeSql.storeReadIn`); a limited grant is enough to read. See [M13](../modules/M13-reports.md).

### Ward assignment

Added by AHMS-240. The nurse rule ("own ward only") uses `core.user_ward` (user, `ward_code`), one row per ward a user is assigned to. `PrincipalLoader` puts the codes into `AhmsPrincipal.wardIds()`, and `DataScope.requireWard` refuses any ward not in that set. A user with no rows sees no ward, so the default is the safe direction. The table holds no seed data: an admin assigns wards.

`ward_code` is text with no foreign key yet, like `core.user_store_scope.location_code`. The codes are those of `ipd.ward` (AHMS-74). An admin assigns wards through `/api/v1/admin/users/{userId}/wards` (AHMS-241, needs `user.manage`; see [ward-assignment API](../api/ward-assignment.md)). A change applies from the user's next request, because the principal is built for every request (AHMS-123). Every change is audited with a hash of the ward set before and after. The admin screen is not built yet: it waits for the user screens (AHMS-137, AHMS-141).
