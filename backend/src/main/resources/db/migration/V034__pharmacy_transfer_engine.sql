-- Transfer documents (AHMS-105): safe retries of a request, finished transfers that stay finished, and the record of
-- goods that did not arrive as issued.

ALTER TABLE pharmacy.transfer
    ADD COLUMN request_key varchar(100),       -- what the client sent, so a retried request adds nothing
    ADD CONSTRAINT transfer_request_key UNIQUE (request_key),
    ADD CONSTRAINT transfer_request_key_not_blank CHECK (btrim(request_key) <> '');

CREATE FUNCTION pharmacy.transfer_protect() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'a transfer is never deleted' USING ERRCODE = 'restrict_violation';
    END IF;
    IF OLD.status IN ('RECEIVED', 'REJECTED', 'CANCELLED') THEN
        RAISE EXCEPTION 'a finished transfer cannot change' USING ERRCODE = 'restrict_violation';
    END IF;
    -- Rejected and cancelled are reachable only before issue; an issued transfer can only be received.
    IF NEW.status <> OLD.status AND NOT (CASE OLD.status
            WHEN 'REQUESTED' THEN NEW.status IN ('PART_ISSUED', 'ISSUED', 'REJECTED', 'CANCELLED')
            ELSE NEW.status = 'RECEIVED' END) THEN
        RAISE EXCEPTION 'a % transfer cannot go to %', OLD.status, NEW.status USING ERRCODE = 'restrict_violation';
    END IF;
    IF OLD.issued_at IS NOT NULL
            AND (NEW.issued_by, NEW.issued_at) IS DISTINCT FROM (OLD.issued_by, OLD.issued_at) THEN
        RAISE EXCEPTION 'who issued a transfer and when cannot change' USING ERRCODE = 'restrict_violation';
    END IF;
    IF (NEW.transfer_no, NEW.from_location_code, NEW.to_location_code)
            IS DISTINCT FROM (OLD.transfer_no, OLD.from_location_code, OLD.to_location_code) THEN
        RAISE EXCEPTION 'the number and places of a transfer cannot change' USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NULL;
END $$;
-- AFTER, so a bad value is still reported by the constraint it breaks.
CREATE TRIGGER transfer_protect AFTER UPDATE OR DELETE ON pharmacy.transfer
    FOR EACH ROW EXECUTE FUNCTION pharmacy.transfer_protect();

-- Waits for review. Quantities are in the item's base unit; damaged goods are not added to stock.
CREATE TABLE pharmacy.transfer_variance (
    transfer_line_id bigint NOT NULL,
    lot_id bigint NOT NULL,                    -- the sender's lot
    qty_short numeric(12,3) NOT NULL,
    qty_damaged numeric(12,3) NOT NULL,
    recorded_by varchar(100) NOT NULL,
    recorded_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (transfer_line_id, lot_id),
    CONSTRAINT transfer_variance_drawn_lot_fk FOREIGN KEY (transfer_line_id, lot_id)
        REFERENCES pharmacy.transfer_line_lot (transfer_line_id, lot_id),
    CONSTRAINT transfer_variance_qty CHECK (qty_short >= 0 AND qty_damaged >= 0 AND qty_short + qty_damaged > 0
        AND qty_short <> 'NaN' AND qty_damaged <> 'NaN'),
    CONSTRAINT transfer_variance_recorded_by_not_blank CHECK (btrim(recorded_by) <> '')
);

-- Lines are fixed once the transfer leaves REQUESTED.
CREATE FUNCTION pharmacy.transfer_line_protect() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF EXISTS (SELECT 1 FROM pharmacy.transfer WHERE status <> 'REQUESTED'
            AND id IN (CASE WHEN TG_OP = 'DELETE' THEN OLD.transfer_id ELSE NEW.transfer_id END,
                       CASE WHEN TG_OP = 'INSERT' THEN NEW.transfer_id ELSE OLD.transfer_id END)) THEN
        RAISE EXCEPTION 'the lines of an issued or finished transfer cannot change'
            USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NULL;
END $$;
CREATE TRIGGER transfer_line_protect AFTER INSERT OR UPDATE OR DELETE ON pharmacy.transfer_line
    FOR EACH ROW EXECUTE FUNCTION pharmacy.transfer_line_protect();

-- Lots are drawn while the transfer is REQUESTED (the issue). Afterwards only the receipt fills in what arrived.
CREATE FUNCTION pharmacy.transfer_line_lot_protect() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    states varchar[];
BEGIN
    -- Both the line a row leaves and the line it joins, so a drawn lot cannot be moved off an issued transfer.
    SELECT array_agg(t.status) INTO states FROM pharmacy.transfer t
    JOIN pharmacy.transfer_line l ON l.transfer_id = t.id
    WHERE l.id IN (CASE WHEN TG_OP = 'DELETE' THEN OLD.transfer_line_id ELSE NEW.transfer_line_id END,
                   CASE WHEN TG_OP = 'INSERT' THEN NEW.transfer_line_id ELSE OLD.transfer_line_id END);
    IF 'REQUESTED' = ALL (states) THEN
        RETURN NULL;
    END IF;
    IF TG_OP <> 'UPDATE' OR NOT states <@ ARRAY['ISSUED', 'PART_ISSUED']::varchar[] THEN
        RAISE EXCEPTION 'the drawn lots of this transfer cannot change' USING ERRCODE = 'restrict_violation';
    END IF;
    IF (NEW.transfer_line_id, NEW.lot_id, NEW.item_id, NEW.qty_issued)
            IS DISTINCT FROM (OLD.transfer_line_id, OLD.lot_id, OLD.item_id, OLD.qty_issued) THEN
        RAISE EXCEPTION 'the drawn lots of this transfer cannot change' USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NULL;
END $$;
CREATE TRIGGER transfer_line_lot_protect AFTER INSERT OR UPDATE OR DELETE ON pharmacy.transfer_line_lot
    FOR EACH ROW EXECUTE FUNCTION pharmacy.transfer_line_lot_protect();

CREATE FUNCTION pharmacy.transfer_variance_protect() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'pharmacy.transfer_variance is append-only' USING ERRCODE = 'restrict_violation';
END $$;
CREATE TRIGGER transfer_variance_protect BEFORE UPDATE OR DELETE ON pharmacy.transfer_variance
    FOR EACH ROW EXECUTE FUNCTION pharmacy.transfer_variance_protect();
CREATE TRIGGER transfer_variance_no_truncate BEFORE TRUNCATE ON pharmacy.transfer_variance
    FOR EACH STATEMENT EXECUTE FUNCTION pharmacy.transfer_variance_protect();
REVOKE DELETE, TRUNCATE ON pharmacy.transfer_variance FROM PUBLIC, CURRENT_USER;
