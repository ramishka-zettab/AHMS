-- Seed for the number sequences (AHMS-149). Repeatable: runs again whenever this file changes.
-- Adds missing document types only. It never updates a row, so a format an admin edited and every counter survive.
-- Formats are the standard defaults for Q8 (patient, invoice, receipt), Q11 (queue tokens) and Q14 (prescription pad),
-- built on by decision of the project owner but not yet approved by the hospital. The visit number format was
-- chosen by the project owner (AHMS-84, 2026-12-28).
-- Other modules add their own document
-- type here when they need one (docs/number-sequences.md). Source: AHMS-149.

INSERT INTO core.number_sequence (doc_type, name, format, reset, source)
VALUES
    ('PATIENT',           'Patient number',            'PID{NNNNNN}',         'NEVER',  'Q8 standard default'),
    ('INVOICE',           'Invoice number',            'INV-{YYYY}-{NNNNNN}', 'YEARLY', 'Q8 standard default'),
    ('RECEIPT',           'Receipt number',            'RCP-{YYYY}-{NNNNNN}', 'YEARLY', 'Q8 standard default'),
    ('APPOINTMENT_TOKEN', 'Appointment queue token',   'A-{NNN}',             'DAILY',  'Q11 standard default'),
    ('WALKIN_TOKEN',      'Walk-in queue token',       'W-{NNN}',             'DAILY',  'Q11 standard default'),
    ('PRESCRIPTION',      'Prescription pad number',   'P-{NNNNNN}',          'NEVER',  'Q14 standard default'),
    ('VISIT',             'Visit number',              'V-{YYYY}-{NNNNNN}',   'YEARLY', 'AHMS-84 project owner'),
    ('MEDICINE_CODE',     'Medicine item code',        'MED-{NNN}',           'NEVER',  'Prototype v10 format (AHMS-80)'),
    ('TRANSFER',          'Stock transfer number',     'TR-{YYYY}-{NNNNNN}',  'YEARLY', 'AHMS-105 proposed'),
    -- Not PRESCRIPTION above: that is the number printed on the paper pads.
    ('RX',                'Prescription number',       'RX-{NNNNNN}',         'NEVER',  'AHMS-116 proposed'),
    ('PACKAGE',           'Package sale number',       'PKS-{NNNNNN}',        'NEVER',  'AHMS-53 proposed')
ON CONFLICT (doc_type) DO NOTHING;
