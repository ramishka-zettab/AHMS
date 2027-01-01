-- AHMS-121: the statuses dispensing needs (PART_DISPENSED, DISPENSED, SENT_BACK). A prescription with a dispensing
-- (V057) is never sent back or marked entered in error.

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
    IF NEW.status IN ('SENT_BACK', 'ENTERED_IN_ERROR')
        AND EXISTS (SELECT 1 FROM pharmacy.dispensing d WHERE d.prescription_id = OLD.id) THEN
        RAISE EXCEPTION 'a dispensed prescription cannot be sent back or marked entered in error'
            USING ERRCODE = 'restrict_violation';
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

-- What one unit of the line was in base units when it was saved: an admin may change a medicine's units later, and the
-- prescription must still mean the same amount. Stops, changing nothing, if a saved line's unit is already gone.
ALTER TABLE clinical.prescription_line ADD COLUMN factor_to_base numeric(12,3);

-- UPDATE stays granted from here on (V051 had revoked it): the foreign key from pharmacy.dispensing_line locks the row
-- FOR KEY SHARE, which needs it. prescription_line_protect still refuses every real update.
GRANT UPDATE ON clinical.prescription_line TO CURRENT_USER;
ALTER TABLE clinical.prescription_line DISABLE TRIGGER prescription_line_protect;
UPDATE clinical.prescription_line l SET factor_to_base = c.factor_to_base
    FROM pharmacy.item_unit_conversion c WHERE c.item_id = l.item_id AND c.unit_code = l.unit_code;
ALTER TABLE clinical.prescription_line ENABLE TRIGGER prescription_line_protect;
ALTER TABLE clinical.prescription_line ALTER COLUMN factor_to_base SET NOT NULL;

CREATE FUNCTION clinical.prescription_line_factor() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    SELECT c.factor_to_base INTO NEW.factor_to_base FROM pharmacy.item_unit_conversion c
        WHERE c.item_id = NEW.item_id AND c.unit_code = NEW.unit_code;
    RETURN NEW;
END;
$$;
CREATE TRIGGER prescription_line_factor BEFORE INSERT ON clinical.prescription_line
    FOR EACH ROW EXECUTE FUNCTION clinical.prescription_line_factor();
