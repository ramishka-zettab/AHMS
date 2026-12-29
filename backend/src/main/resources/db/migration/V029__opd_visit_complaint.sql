-- Walk-in check-in (AHMS-100): the main complaint reception may note for a visit. Optional free text, never required.

ALTER TABLE opd.visit
    ADD COLUMN complaint varchar(500),
    ADD CONSTRAINT visit_complaint CHECK (btrim(complaint) <> '');
