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
    IF NEW.status = 'REQUESTED' AND OLD.status <> 'REQUESTED' THEN
        RAISE EXCEPTION 'an issued transfer cannot go back' USING ERRCODE = 'restrict_violation';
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

CREATE FUNCTION pharmacy.transfer_variance_protect() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'pharmacy.transfer_variance is append-only' USING ERRCODE = 'restrict_violation';
END $$;
CREATE TRIGGER transfer_variance_protect BEFORE UPDATE OR DELETE ON pharmacy.transfer_variance
    FOR EACH ROW EXECUTE FUNCTION pharmacy.transfer_variance_protect();
