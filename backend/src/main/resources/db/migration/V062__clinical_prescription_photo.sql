-- AHMS-116: a photo (or scan) of the doctor's paper, kept with the prescription typed from it. The file is in private
-- storage. Rows are only added: a poor photo is followed by a better one, and the newest is shown. It is not a patient
-- document, so it does not appear in that list.

CREATE TABLE clinical.prescription_photo (
    id              bigint       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    prescription_id bigint       NOT NULL REFERENCES clinical.prescription (id),
    storage_key     varchar(100) NOT NULL,
    content_type    varchar(50)  NOT NULL,
    size_bytes      bigint       NOT NULL,
    uploaded_at     timestamptz  NOT NULL DEFAULT now(),
    uploaded_by     bigint       NOT NULL REFERENCES core.app_user (id),
    CONSTRAINT prescription_photo_storage_key_key UNIQUE (storage_key),
    CONSTRAINT prescription_photo_content_type CHECK (content_type IN ('application/pdf', 'image/jpeg', 'image/png')),
    CONSTRAINT prescription_photo_size_positive CHECK (size_bytes > 0)
);
CREATE INDEX prescription_photo_prescription_id_idx ON clinical.prescription_photo (prescription_id, id);

CREATE FUNCTION clinical.prescription_photo_protect() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'prescription photos are never changed or removed' USING ERRCODE = 'restrict_violation';
END;
$$;

CREATE TRIGGER prescription_photo_protect BEFORE UPDATE OR DELETE ON clinical.prescription_photo
    FOR EACH ROW EXECUTE FUNCTION clinical.prescription_photo_protect();
CREATE TRIGGER prescription_photo_protect_truncate BEFORE TRUNCATE ON clinical.prescription_photo
    FOR EACH STATEMENT EXECUTE FUNCTION clinical.prescription_photo_protect();

REVOKE UPDATE, DELETE, TRUNCATE ON clinical.prescription_photo FROM PUBLIC, CURRENT_USER;
