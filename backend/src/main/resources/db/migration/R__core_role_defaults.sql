-- Default roles and their starting grants (AHMS-118). Repeatable: runs after R__core_permission_catalogue.sql
-- (Flyway orders repeatable scripts by name).
-- Source: [PLAN] "Permissions" matrix and "Users" role cards. F in the plan matrix = limited false, L = limited true.
-- Insert-only: a role is added only when its code is missing, and default grants go only to roles created
-- in this same run. So a grant that admin removed or changed is never put back, and a role added to this
-- file later still gets its defaults. [V10] role-builder keys are a follow-up (AHMS-235).

WITH new_role AS (
    INSERT INTO core.role (code, name, description)
    VALUES
        ('ADMIN',         'Admin',                      'Manages users, roles, permissions and settings'),
        ('RECEPTION',     'Receptionist',               'Registers patients and books appointments'),
        ('DOCTOR',        'Doctor',                     'Sees patients, records diagnoses, admits and discharges'),
        ('NURSE',         'Nurse',                      'Cares for admitted patients in a ward'),
        ('THERAPIST',     'Therapist',                  'Records Panchakarma and other therapy sessions'),
        ('PHARMACIST',    'Pharmacist',                 'Enters, verifies and dispenses prescriptions and runs the counter stock'),
        ('CASHIER',       'Cashier',                    'Creates invoices and takes payments'),
        ('STORE1_KEEPER', 'Head Office store keeper',   'Runs the Head Office store (Store 1)'),
        ('STORE2_KEEPER', 'Manufacturing store keeper', 'Runs the Manufacturing store (Store 2) and production')
    ON CONFLICT (code) DO NOTHING
    RETURNING id, code
)
INSERT INTO core.role_permission (role_id, permission_id, limited)
SELECT r.id, p.id, g.limited
FROM new_role r
JOIN (VALUES
    ('ADMIN', 'patient.view', true),
    ('ADMIN', 'duplicate.review', false),
    ('ADMIN', 'package.sell', true),
    ('ADMIN', 'package.cancel', false),
    ('ADMIN', 'invoice.discount', false),
    ('ADMIN', 'refund.approve', false),
    ('ADMIN', 'report.financial', false),
    ('ADMIN', 'user.manage', false),
    ('ADMIN', 'role.manage', false),
    ('ADMIN', 'audit.view', false),
    ('ADMIN', 'store1.view', true),
    ('ADMIN', 'store1.receive', true),
    ('ADMIN', 'store1.issue', true),
    ('ADMIN', 'store1.count', true),
    ('ADMIN', 'store2.view', true),
    ('ADMIN', 'store2.receive', true),
    ('ADMIN', 'store2.issue', true),
    ('ADMIN', 'store2.count', true),
    ('ADMIN', 'stock.count.approve', false),
    ('ADMIN', 'recipe.manage', true),
    ('ADMIN', 'production.record', true),
    ('ADMIN', 'dayprint.print', false),
    ('ADMIN', 'report.view', false),
    ('ADMIN', 'sync.status.view', false),
    ('ADMIN', 'conflict.resolve', false),
    ('ADMIN', 'user.scope.assign', false),
    ('ADMIN', 'settings.edit', false),

    ('RECEPTION', 'patient.view', false),
    ('RECEPTION', 'patient.document.view', false),
    ('RECEPTION', 'patient.document.upload', false),
    ('RECEPTION', 'patient.create', false),
    ('RECEPTION', 'appointment.manage', false),
    ('RECEPTION', 'bed.allocate', true),
    ('RECEPTION', 'package.sell', false),
    ('RECEPTION', 'dayprint.print', false),

    ('DOCTOR', 'patient.view', false),
    ('DOCTOR', 'patient.document.view', false),
    ('DOCTOR', 'patient.document.upload', false),
    ('DOCTOR', 'consultation.view', false),
    ('DOCTOR', 'queue.serve', false),
    ('DOCTOR', 'admission.create', false),
    ('DOCTOR', 'discharge.authorize', false),
    ('DOCTOR', 'bed.allocate', false),
    ('DOCTOR', 'nursing.note', false),
    ('DOCTOR', 'vitals.record', false),
    ('DOCTOR', 'therapy.session.record', true),
    ('DOCTOR', 'treatment.plan.manage', false),
    ('DOCTOR', 'settings.clinical.approve', false),

    ('NURSE', 'patient.view', false),
    ('NURSE', 'consultation.view', true),
    ('NURSE', 'bed.allocate', false),
    ('NURSE', 'nursing.note', false),
    ('NURSE', 'vitals.record', false),
    ('NURSE', 'mar.administer', false),
    ('NURSE', 'dayprint.print', false),

    ('THERAPIST', 'patient.view', true),
    ('THERAPIST', 'consultation.view', true),
    ('THERAPIST', 'treatment.plan.manage', false),
    ('THERAPIST', 'therapy.session.record', false),

    ('PHARMACIST', 'patient.view', true),
    ('PHARMACIST', 'prescription.enter', false),
    ('PHARMACIST', 'prescription.verify', false),
    ('PHARMACIST', 'pharmacy.dispense', false),
    ('PHARMACIST', 'inventory.view', false),
    ('PHARMACIST', 'catalogue.manage', false),
    ('PHARMACIST', 'inventory.receive', false),
    ('PHARMACIST', 'inventory.adjust', false),
    ('PHARMACIST', 'report.financial', true),
    ('PHARMACIST', 'transfer.request', false),
    ('PHARMACIST', 'transfer.issue', true),
    ('PHARMACIST', 'transfer.receive', true),
    ('PHARMACIST', 'dayprint.print', false),
    ('PHARMACIST', 'report.view', false),
    ('PHARMACIST', 'sync.status.view', true),
    ('PHARMACIST', 'conflict.resolve', true),

    ('CASHIER', 'patient.view', true),
    ('CASHIER', 'package.sell', false),
    ('CASHIER', 'invoice.create', false),
    ('CASHIER', 'invoice.finalize', false),
    ('CASHIER', 'invoice.discount', true),
    ('CASHIER', 'payment.receive', false),
    ('CASHIER', 'refund.request', false),
    ('CASHIER', 'report.financial', true),
    ('CASHIER', 'dayprint.print', false),
    ('CASHIER', 'report.view', false),
    ('CASHIER', 'sync.status.view', true),
    ('CASHIER', 'conflict.resolve', true),

    ('STORE1_KEEPER', 'transfer.issue', false),
    ('STORE1_KEEPER', 'transfer.receive', false),
    ('STORE1_KEEPER', 'store1.view', false),
    ('STORE1_KEEPER', 'store1.receive', false),
    ('STORE1_KEEPER', 'store1.issue', false),
    ('STORE1_KEEPER', 'store1.count', false),
    ('STORE1_KEEPER', 'dayprint.print', false),
    ('STORE1_KEEPER', 'report.view', false),
    ('STORE1_KEEPER', 'sync.status.view', true),
    ('STORE1_KEEPER', 'conflict.resolve', true),

    ('STORE2_KEEPER', 'transfer.issue', false),
    ('STORE2_KEEPER', 'transfer.receive', false),
    ('STORE2_KEEPER', 'store2.view', false),
    ('STORE2_KEEPER', 'store2.receive', false),
    ('STORE2_KEEPER', 'store2.issue', false),
    ('STORE2_KEEPER', 'store2.count', false),
    ('STORE2_KEEPER', 'qc.approve', false),
    ('STORE2_KEEPER', 'recipe.manage', false),
    ('STORE2_KEEPER', 'production.record', false),
    ('STORE2_KEEPER', 'dayprint.print', false),
    ('STORE2_KEEPER', 'report.view', false),
    ('STORE2_KEEPER', 'sync.status.view', true),
    ('STORE2_KEEPER', 'conflict.resolve', true)
) AS g (role_code, permission_key, limited) ON g.role_code = r.code
JOIN core.permission p ON p.key = g.permission_key;
