-- AHMS-116: the doctor's paper prescription as the pharmacist typed and checked it. A prescription is saved already
-- checked and is never edited or deleted; one saved by mistake is marked "entered in error" with a reason, which frees
-- its paper number. Holds no price and changes no stock (dispensing is AHMS-121).

CREATE TABLE clinical.prescription (
    id           bigint       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    entry_key    uuid         NOT NULL,          -- made by the client, so a retry saves nothing twice
    rx_no        varchar(60)  NOT NULL,
    paper_no     varchar(8),                     -- the number printed on the pad; null when the paper has none
    patient_id   bigint       NOT NULL REFERENCES patient.patient (id),
    visit_id     bigint       NOT NULL REFERENCES opd.visit (id),
    doctor_id    bigint       NOT NULL REFERENCES opd.doctor_profile (id),
    status       varchar(20)  NOT NULL DEFAULT 'CHECKED',
    event_at     timestamptz  NOT NULL,
    entered_at   timestamptz  NOT NULL,
    entered_by   varchar(100) NOT NULL,
    checked_at   timestamptz  NOT NULL,
    checked_by   varchar(100) NOT NULL,
    error_reason varchar(500),
    error_at     timestamptz,
    error_by     varchar(100),
    created_at   timestamptz  NOT NULL DEFAULT now(),   -- never set by the application
    lock_version bigint       NOT NULL DEFAULT 0,
    CONSTRAINT prescription_entry_key_key UNIQUE (entry_key),
    CONSTRAINT prescription_rx_no_key UNIQUE (rx_no),
    CONSTRAINT prescription_paper_no_format CHECK (paper_no ~ '^P-[0-9]{6}$'),
    CONSTRAINT prescription_status CHECK (status IN ('CHECKED', 'ENTERED_IN_ERROR')),
    CONSTRAINT prescription_error_complete CHECK ((status = 'ENTERED_IN_ERROR') = (error_reason IS NOT NULL)
        AND (status = 'ENTERED_IN_ERROR') = (error_at IS NOT NULL)
        AND (status = 'ENTERED_IN_ERROR') = (error_by IS NOT NULL)),
    CONSTRAINT prescription_error_reason_not_blank CHECK (btrim(error_reason) <> '')
);

CREATE UNIQUE INDEX prescription_paper_no_key ON clinical.prescription (paper_no)
    WHERE status <> 'ENTERED_IN_ERROR';
CREATE INDEX prescription_patient_id_idx ON clinical.prescription (patient_id);
CREATE INDEX prescription_visit_id_idx ON clinical.prescription (visit_id);
CREATE INDEX prescription_doctor_id_idx ON clinical.prescription (doctor_id);
-- The dispense queue, oldest first.
CREATE INDEX prescription_queue_idx ON clinical.prescription (event_at, id) WHERE status = 'CHECKED';

CREATE TABLE clinical.prescription_line (
    prescription_id bigint        NOT NULL REFERENCES clinical.prescription (id),
    line_no         integer       NOT NULL,
    item_id         bigint        NOT NULL REFERENCES pharmacy.item (id),
    dose            varchar(200)  NOT NULL,
    frequency_code  varchar(49),                -- core list medicine_frequency
    when_code       varchar(49),                -- core list medicine_when
    route           varchar(10)   NOT NULL,
    days            integer       NOT NULL,
    qty             numeric(12,3) NOT NULL,
    unit_code       varchar(49)   NOT NULL,     -- the item's dispensed unit when saved
    CONSTRAINT prescription_line_line_no_key PRIMARY KEY (prescription_id, line_no),
    CONSTRAINT prescription_line_dose_not_blank CHECK (btrim(dose) <> ''),
    CONSTRAINT prescription_line_route CHECK (route IN ('ORAL', 'EXTERNAL')),
    CONSTRAINT prescription_line_external_route CHECK (when_code <> 'EXTERNAL_ONLY' OR route = 'EXTERNAL'),
    CONSTRAINT prescription_line_days_positive CHECK (days > 0),
    CONSTRAINT prescription_line_qty_positive CHECK (qty > 0 AND qty <> 'NaN')
);
CREATE INDEX prescription_line_item_id_idx ON clinical.prescription_line (item_id);

-- AHMS-121 replaces this function to allow its own status changes.
CREATE FUNCTION clinical.prescription_protect() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP <> 'UPDATE' THEN
        RAISE EXCEPTION 'prescriptions are never deleted' USING ERRCODE = 'restrict_violation';
    END IF;
    IF OLD.status <> 'CHECKED' OR NEW.status <> 'ENTERED_IN_ERROR'
        OR (to_jsonb(NEW) - ARRAY['status', 'error_reason', 'error_at', 'error_by', 'lock_version'])
            IS DISTINCT FROM
           (to_jsonb(OLD) - ARRAY['status', 'error_reason', 'error_at', 'error_by', 'lock_version']) THEN
        RAISE EXCEPTION 'a saved prescription is never edited, only marked entered in error'
            USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER prescription_protect BEFORE UPDATE OR DELETE ON clinical.prescription
    FOR EACH ROW EXECUTE FUNCTION clinical.prescription_protect();
CREATE TRIGGER prescription_protect_truncate BEFORE TRUNCATE ON clinical.prescription
    FOR EACH STATEMENT EXECUTE FUNCTION clinical.prescription_protect();

-- Lines belong to what was checked: they are written in the transaction that saves the prescription, and never after.
-- now() is the start of the transaction, so it equals created_at only there.
CREATE FUNCTION clinical.prescription_line_protect() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP <> 'INSERT' THEN
        RAISE EXCEPTION 'prescription lines cannot be changed or removed' USING ERRCODE = 'restrict_violation';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM clinical.prescription p WHERE p.id = NEW.prescription_id AND p.created_at = now()
            AND p.status = 'CHECKED') THEN
        RAISE EXCEPTION 'lines are added only when the prescription is saved' USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER prescription_line_protect BEFORE INSERT OR UPDATE OR DELETE ON clinical.prescription_line
    FOR EACH ROW EXECUTE FUNCTION clinical.prescription_line_protect();
CREATE TRIGGER prescription_line_protect_truncate BEFORE TRUNCATE ON clinical.prescription_line
    FOR EACH STATEMENT EXECUTE FUNCTION clinical.prescription_line_protect();

REVOKE DELETE, TRUNCATE ON clinical.prescription, clinical.prescription_line FROM PUBLIC, CURRENT_USER;
REVOKE UPDATE ON clinical.prescription_line FROM PUBLIC, CURRENT_USER;
