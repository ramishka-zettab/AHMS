-- Patient documents (AHMS-63): the database refuses a row the upload rules would never write. The table is from V010
-- and had no writer before this; a row that breaks a rule stops the migration and is not changed.
ALTER TABLE patient.patient_document
    ADD CONSTRAINT patient_document_content_type
        CHECK (content_type IN ('application/pdf', 'image/jpeg', 'image/png')),
    ADD CONSTRAINT patient_document_name_not_blank CHECK (btrim(name) <> '');
