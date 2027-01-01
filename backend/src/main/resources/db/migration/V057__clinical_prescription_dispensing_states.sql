-- AHMS-121: the statuses dispensing needs (PART_DISPENSED, DISPENSED, SENT_BACK). A prescription with a dispensing
-- (V056) is never sent back or marked entered in error.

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
