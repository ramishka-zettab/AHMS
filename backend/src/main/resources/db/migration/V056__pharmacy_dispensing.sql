-- AHMS-121: what was dispensed against a prescription, and the statuses dispensing needs (PART_DISPENSED, DISPENSED,
-- SENT_BACK). A dispensing is never changed or deleted. Holds no price; stock moves in pharmacy.stock_ledger.
-- Quantities are in the item's base unit.

ALTER TABLE clinical.prescription
    ADD COLUMN send_back_reason_code varchar(49),    -- core list prescription_send_back_reason
    ADD COLUMN sent_back_at timestamptz,
    ADD COLUMN sent_back_by varchar(100),
    DROP CONSTRAINT prescription_status,
    ADD CONSTRAINT prescription_status CHECK (status IN
        ('CHECKED', 'PART_DISPENSED', 'DISPENSED', 'SENT_BACK', 'ENTERED_IN_ERROR')),
    -- All three or none; required when sent back, and kept if that prescription is later marked entered in error.
    ADD CONSTRAINT prescription_send_back_complete CHECK (
        num_nulls(send_back_reason_code, sent_back_at, sent_back_by) IN (0, 3)
        AND (status <> 'SENT_BACK' OR sent_back_at IS NOT NULL)
        AND (sent_back_at IS NULL OR status IN ('SENT_BACK', 'ENTERED_IN_ERROR')));

DROP INDEX clinical.prescription_queue_idx;
CREATE INDEX prescription_queue_idx ON clinical.prescription (event_at, id)
    WHERE status IN ('CHECKED', 'PART_DISPENSED');

CREATE OR REPLACE FUNCTION clinical.prescription_protect() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    changeable text[] := ARRAY['status', 'lock_version'];
BEGIN
    IF TG_OP <> 'UPDATE' THEN
        RAISE EXCEPTION 'prescriptions are never deleted' USING ERRCODE = 'restrict_violation';
    END IF;
    IF NEW.status = 'ENTERED_IN_ERROR' THEN
        changeable := changeable || ARRAY['error_reason', 'error_at', 'error_by'];
    ELSIF NEW.status = 'SENT_BACK' THEN
        changeable := changeable || ARRAY['send_back_reason_code', 'sent_back_at', 'sent_back_by'];
    END IF;
    IF NOT ((OLD.status = 'CHECKED'
                AND NEW.status IN ('PART_DISPENSED', 'DISPENSED', 'SENT_BACK', 'ENTERED_IN_ERROR'))
            OR (OLD.status = 'PART_DISPENSED' AND NEW.status IN ('PART_DISPENSED', 'DISPENSED'))
            OR (OLD.status = 'SENT_BACK' AND NEW.status = 'ENTERED_IN_ERROR'))
        OR (to_jsonb(NEW) - changeable) IS DISTINCT FROM (to_jsonb(OLD) - changeable) THEN
        RAISE EXCEPTION 'a saved prescription is never edited, only moved to an allowed status'
            USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TABLE pharmacy.dispensing (
    id                   bigint       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    entry_key            uuid         NOT NULL,       -- made by the client, so a retry dispenses nothing twice
    prescription_id      bigint       NOT NULL REFERENCES clinical.prescription (id),
    event_at             timestamptz  NOT NULL,
    entered_at           timestamptz  NOT NULL DEFAULT now(),
    dispensed_by         varchar(100) NOT NULL,
    -- Set when an allergy matched and the pharmacist confirmed checking with the prescriber.
    allergy_confirmed_by varchar(100),
    allergy_confirmed_at timestamptz,
    created_at           timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT dispensing_entry_key_key UNIQUE (entry_key),
    CONSTRAINT dispensing_id_prescription_key UNIQUE (id, prescription_id),
    CONSTRAINT dispensing_allergy_complete CHECK (num_nulls(allergy_confirmed_by, allergy_confirmed_at) IN (0, 2))
);
CREATE INDEX dispensing_prescription_id_idx ON pharmacy.dispensing (prescription_id);

-- One row per lot used for a prescription line.
CREATE TABLE pharmacy.dispensing_line (
    dispensing_id   bigint        NOT NULL,
    prescription_id bigint        NOT NULL,
    line_no         integer       NOT NULL,
    lot_id          bigint        NOT NULL REFERENCES pharmacy.lot (id),
    qty             numeric(12,3) NOT NULL,
    CONSTRAINT dispensing_line_key PRIMARY KEY (dispensing_id, line_no, lot_id),
    CONSTRAINT dispensing_line_dispensing_fk FOREIGN KEY (dispensing_id, prescription_id)
        REFERENCES pharmacy.dispensing (id, prescription_id),
    CONSTRAINT dispensing_line_prescription_line_fk FOREIGN KEY (prescription_id, line_no)
        REFERENCES clinical.prescription_line (prescription_id, line_no),
    CONSTRAINT dispensing_line_qty_positive CHECK (qty > 0 AND qty <> 'NaN')
);
CREATE INDEX dispensing_line_prescription_idx ON pharmacy.dispensing_line (prescription_id, line_no);
CREATE INDEX dispensing_line_lot_id_idx ON pharmacy.dispensing_line (lot_id);

-- Locks the prescription, so two dispensings of it cannot run side by side.
CREATE FUNCTION pharmacy.dispensing_check() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    PERFORM 1 FROM clinical.prescription WHERE id = NEW.prescription_id
        AND status IN ('CHECKED', 'PART_DISPENSED') FOR UPDATE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'only a waiting prescription is dispensed' USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER dispensing_check BEFORE INSERT ON pharmacy.dispensing
    FOR EACH ROW EXECUTE FUNCTION pharmacy.dispensing_check();

-- Lines are written in the transaction that saves the dispensing; a prescription line is given in one dispensing only.
CREATE FUNCTION pharmacy.dispensing_line_check() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pharmacy.dispensing d WHERE d.id = NEW.dispensing_id AND d.created_at = now()) THEN
        RAISE EXCEPTION 'lines are added only when the dispensing is saved' USING ERRCODE = 'restrict_violation';
    END IF;
    IF EXISTS (SELECT 1 FROM pharmacy.dispensing_line l WHERE l.prescription_id = NEW.prescription_id
            AND l.line_no = NEW.line_no AND l.dispensing_id <> NEW.dispensing_id) THEN
        RAISE EXCEPTION 'this prescription line was already dispensed' USING ERRCODE = 'restrict_violation';
    END IF;
    IF EXISTS (SELECT 1 FROM pharmacy.lot l JOIN clinical.prescription_line p ON p.prescription_id = NEW.prescription_id
            AND p.line_no = NEW.line_no WHERE l.id = NEW.lot_id AND l.item_id <> p.item_id) THEN
        RAISE EXCEPTION 'the lot is not of the prescribed medicine' USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER dispensing_line_check BEFORE INSERT ON pharmacy.dispensing_line
    FOR EACH ROW EXECUTE FUNCTION pharmacy.dispensing_line_check();

CREATE FUNCTION pharmacy.dispensing_protect() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'a dispensing cannot be changed or removed' USING ERRCODE = 'restrict_violation';
END;
$$;
CREATE TRIGGER dispensing_protect BEFORE UPDATE OR DELETE ON pharmacy.dispensing
    FOR EACH ROW EXECUTE FUNCTION pharmacy.dispensing_protect();
CREATE TRIGGER dispensing_protect_truncate BEFORE TRUNCATE ON pharmacy.dispensing
    FOR EACH STATEMENT EXECUTE FUNCTION pharmacy.dispensing_protect();
CREATE TRIGGER dispensing_line_protect BEFORE UPDATE OR DELETE ON pharmacy.dispensing_line
    FOR EACH ROW EXECUTE FUNCTION pharmacy.dispensing_protect();
CREATE TRIGGER dispensing_line_protect_truncate BEFORE TRUNCATE ON pharmacy.dispensing_line
    FOR EACH STATEMENT EXECUTE FUNCTION pharmacy.dispensing_protect();

REVOKE UPDATE, DELETE, TRUNCATE ON pharmacy.dispensing, pharmacy.dispensing_line FROM PUBLIC, CURRENT_USER;
