-- Data scope of the default roles (AHMS-141), from docs/security/data-scope.md. Runs after R__core_role_defaults.
-- Insert-only: a role gets its text and store access once, while it has no text, so admin changes are never undone.

WITH seeded AS (
    UPDATE core.role r
    SET can_see = s.can_see, cannot_see = s.cannot_see
    FROM (VALUES
        ('ADMIN', 'Everything. Store data is read-only unless the user also has a store role',
            'Nothing is hidden, and every view is logged'),
        ('RECEPTION', 'Demographics, patient documents, appointments, visits, bed availability', 'Clinical notes, prescriptions, stock'),
        ('DOCTOR', 'Full patient history: visits, prescriptions as typed, dispensing, admissions, allergies',
            'Stock and store data, payments'),
        ('NURSE', 'Admitted patients in their own ward: orders, MAR, vitals, rounds',
            'Other wards (unless the patient is transferred), stock values'),
        ('THERAPIST', 'Own assigned sessions and those patients'' therapy records', 'Other clinical notes, money'),
        ('PHARMACIST', 'Prescriptions, allergies, counter stock, own transfer requests',
            'Store 1 and Store 2 stock (no default; admin decides per role), consultation notes'),
        ('STORE1_KEEPER', 'Store 1 items, batches, ledger, counts, transfers in and out of Store 1',
            'Store 2, patients, prescriptions, money'),
        ('STORE2_KEEPER', 'Store 2 raw materials, lots, quality checks, recipes, production, finished lots, its transfers',
            'Store 1, patients, prescriptions, money'),
        ('CASHIER', 'Charges, invoices, payments, advances', 'Clinical notes, stock')
    ) AS s (code, can_see, cannot_see)
    WHERE r.code = s.code AND r.can_see IS NULL
    RETURNING r.id, r.code
)
INSERT INTO core.role_store_scope (role_id, location_code, level)
SELECT seeded.id, g.location_code, g.level
FROM seeded
JOIN (VALUES
    ('ADMIN', 'S1', 'VIEW'),
    ('ADMIN', 'S2', 'VIEW'),
    ('STORE1_KEEPER', 'S1', 'FULL'),
    ('STORE2_KEEPER', 'S2', 'FULL')
) AS g (role_code, location_code, level) ON g.role_code = seeded.code
ON CONFLICT DO NOTHING;
