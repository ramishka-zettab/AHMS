-- Stock count engine (AHMS-109): what a count needs on top of the AHMS-72 tables, and the rules the database keeps.
-- Nothing wrote these tables before this, so no existing row can fail the new rules.
ALTER TABLE pharmacy.stock_count
    ADD COLUMN blind boolean NOT NULL DEFAULT false,   -- the counters do not see what the system holds
    ADD COLUMN finished_by varchar(100),
    ADD COLUMN finished_at timestamptz,
    ADD CONSTRAINT stock_count_finished CHECK ((finished_by IS NULL) = (finished_at IS NULL)),
    ADD CONSTRAINT stock_count_finished_by_not_blank CHECK (btrim(finished_by) <> '');

-- The lot's last ledger entry when its quantity was entered: a later one means it must be counted again.
-- Who entered the quantity: they cannot approve it.
ALTER TABLE pharmacy.stock_count_line
    ADD COLUMN counted_ledger_id bigint,
    ADD COLUMN counted_by varchar(100),
    ADD CONSTRAINT stock_count_line_counted_by_not_blank CHECK (btrim(counted_by) <> '');

-- Two counts of one place would adjust the same difference twice.
CREATE UNIQUE INDEX stock_count_one_unfinished ON pharmacy.stock_count (location_code)
    WHERE status IN ('OPEN', 'AWAITING_APPROVAL');

CREATE FUNCTION pharmacy.stock_count_final() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'a stock count is never deleted' USING ERRCODE = 'restrict_violation';
    END IF;
    IF OLD.status IN ('POSTED', 'CANCELLED') THEN
        RAISE EXCEPTION 'a finished count cannot change' USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER stock_count_final BEFORE UPDATE OR DELETE ON pharmacy.stock_count
    FOR EACH ROW EXECUTE FUNCTION pharmacy.stock_count_final();

CREATE FUNCTION pharmacy.stock_count_line_open() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF (SELECT status FROM pharmacy.stock_count
            WHERE id = CASE WHEN TG_OP = 'DELETE' THEN OLD.stock_count_id ELSE NEW.stock_count_id END) <> 'OPEN' THEN
        RAISE EXCEPTION 'the lines of a count change only while it is open' USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END;
END $$;
CREATE TRIGGER stock_count_line_open BEFORE INSERT OR UPDATE OR DELETE ON pharmacy.stock_count_line
    FOR EACH ROW EXECUTE FUNCTION pharmacy.stock_count_line_open();
