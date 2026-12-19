# Data scope by role

Source: the system plan, "Data scope" (AHMS-118). A role's permissions say what it may do. Its data scope says whose and which data it may see. Limited grants in [rbac-permissions.md](rbac-permissions.md) are narrowed by these rows. Enforcement is AHMS-126.

Review status: the team lead review of this table is pending.

| Role | Can see | Cannot see |
|---|---|---|
| Admin | Everything. Store data is read-only unless the user also has a store role | Nothing is hidden, and every view is logged |
| Reception | Demographics, appointments, visits, bed availability | Clinical notes, prescriptions, stock |
| Doctor | Full patient history: visits, prescriptions as typed, dispensing, admissions, allergies | Stock and store data, payments |
| Nurse | Admitted patients in their own ward: orders, MAR, vitals, rounds | Other wards (unless the patient is transferred), stock values |
| Therapist | Own assigned sessions and those patients' therapy records | Other clinical notes, money |
| Pharmacist | Prescriptions, allergies, counter stock, own transfer requests | Store 1 and Store 2 stock (no default; admin decides per role, Q15), consultation notes |
| Head Office store keeper | Store 1 items, batches, ledger, counts, transfers in and out of Store 1 | Store 2, patients, prescriptions, money |
| Manufacturing store keeper | Store 2 raw materials, lots, quality checks, recipes, production, finished lots, its transfers | Store 1, patients, prescriptions, money |
| Cashier | Charges, invoices, payments, advances | Clinical notes, stock |

Hospital question Q15 (may the pharmacist see store stock) is answered "set by permissions: admin decides per role". So the Pharmacist default stays as above and admin can change it.

Per-user store scope is stored in `core.user_store_scope` (user, location code, level NONE, VIEW or FULL).
