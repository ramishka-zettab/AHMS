-- AHMS-96: the visit type chosen at booking, stored only when it differs from the patient's usual type, with the
-- reason for the difference. Check-in creates the visit with it. Null means the patient's usual type.
ALTER TABLE opd.appointment
    ADD COLUMN visit_type varchar(20),
    ADD COLUMN type_change_reason varchar(500),
    ADD CONSTRAINT appointment_visit_type CHECK (visit_type IN ('PAYING', 'NON_PAYING')),
    ADD CONSTRAINT appointment_type_change CHECK ((visit_type IS NULL) = (type_change_reason IS NULL)),
    ADD CONSTRAINT appointment_type_change_reason CHECK (btrim(type_change_reason) <> '');
