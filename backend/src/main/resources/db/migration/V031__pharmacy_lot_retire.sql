-- Retiring a lot (AHMS-268): a lot received with a wrong expiry is reversed, then retired, so the same lot number can
-- be received again with the right one. The expiry of a lot and the ledger still never change.

ALTER TABLE pharmacy.lot
    ADD COLUMN retired_at timestamptz,         -- null = in use
    ADD COLUMN retired_by varchar(100),
    ADD COLUMN retire_reason varchar(500),
    ADD CONSTRAINT lot_retired_has_who_and_why
        CHECK (num_nonnulls(retired_at, retired_by, retire_reason) IN (0, 3)),
    ADD CONSTRAINT lot_retired_by_not_blank CHECK (btrim(retired_by) <> ''),
    ADD CONSTRAINT lot_retire_reason_not_blank CHECK (btrim(retire_reason) <> '');

-- One lot in use per number; retired ones do not count.
DROP INDEX pharmacy.lot_number_key;
CREATE UNIQUE INDEX lot_number_key ON pharmacy.lot (item_id, location_code, lower(lot_no))
    WHERE retired_at IS NULL;

CREATE FUNCTION pharmacy.lot_retire_check() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.retired_at IS NOT NULL THEN
        RAISE EXCEPTION 'a retired lot cannot change' USING ERRCODE = 'restrict_violation';
    END IF;
    -- The same number could be received again as available, which would lift the hold.
    IF OLD.state IN ('BLOCKED', 'REJECTED') THEN
        RAISE EXCEPTION 'a blocked or rejected lot cannot be retired' USING ERRCODE = 'restrict_violation';
    END IF;
    -- Every movement is undone, so nothing is on hand and nothing is left to correct on this lot.
    IF EXISTS (SELECT 1 FROM pharmacy.stock_ledger s WHERE s.lot_id = OLD.id AND s.reverses_id IS NULL
            AND NOT EXISTS (SELECT 1 FROM pharmacy.stock_ledger r WHERE r.reverses_id = s.id)) THEN
        RAISE EXCEPTION 'a lot with movements that are not reversed cannot be retired'
            USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER lot_retire_check BEFORE UPDATE ON pharmacy.lot
    FOR EACH ROW WHEN (OLD.retired_at IS NOT NULL OR NEW.retired_at IS NOT NULL)
    EXECUTE FUNCTION pharmacy.lot_retire_check();

-- FOR SHARE makes a movement and a retirement of the same lot wait for each other. The lot is read first and tested
-- after: a condition in the query would leave a lot in use unlocked. Runs as the owner, like stock_ledger_apply.
CREATE FUNCTION pharmacy.stock_ledger_lot_check() RETURNS trigger LANGUAGE plpgsql
    SECURITY DEFINER SET search_path = pharmacy, pg_temp AS $$
DECLARE
    retired timestamptz;
BEGIN
    SELECT retired_at INTO retired FROM pharmacy.lot WHERE id = NEW.lot_id FOR SHARE;
    IF retired IS NOT NULL THEN
        RAISE EXCEPTION 'lot % is retired', NEW.lot_id USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER stock_ledger_lot_check BEFORE INSERT ON pharmacy.stock_ledger
    FOR EACH ROW EXECUTE FUNCTION pharmacy.stock_ledger_lot_check();
REVOKE EXECUTE ON FUNCTION pharmacy.stock_ledger_lot_check() FROM PUBLIC;
