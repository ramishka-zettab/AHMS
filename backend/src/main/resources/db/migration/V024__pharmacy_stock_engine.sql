-- Stock engine (AHMS-72): one ledger for the pharmacy counter (PH), Store 1 (S1) and Store 2 (S2).
-- Quantities are in the item's base unit. On-hand changes only by inserting into stock_ledger.
-- NaN is refused by name: PostgreSQL sorts it above every number, so a range check alone lets it through.

CREATE TABLE pharmacy.stock_location (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    code varchar(50) NOT NULL UNIQUE,          -- same code as core.*_store_scope.location_code
    label_en varchar(200) NOT NULL,
    label_si varchar(200),
    label_ta varchar(200),
    active boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT stock_location_code_format CHECK (code ~ '^[A-Z0-9][A-Z0-9_]*$'),
    CONSTRAINT stock_location_label_en_not_blank CHECK (btrim(label_en) <> '')
);

-- Codes of the units an item may use. Their labels are the core reference list stock_unit.
CREATE TABLE pharmacy.unit (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    code varchar(49) NOT NULL UNIQUE,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT unit_code_format CHECK (code ~ '^[A-Z0-9][A-Z0-9_]*$')
);

CREATE TABLE pharmacy.item (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    code varchar(50) NOT NULL UNIQUE,
    name_en varchar(200) NOT NULL,
    name_si varchar(200),
    name_ta varchar(200),
    name_sanskrit varchar(200),
    form_code varchar(49),                     -- core list medicine_form; null for raw materials
    -- No defaults: a forgotten safety flag must fail, not read as "safe".
    rx_only boolean NOT NULL,
    contains_metal boolean NOT NULL,
    visha boolean NOT NULL,
    external_only boolean NOT NULL,
    bought_unit_code varchar(49) NOT NULL,
    base_unit_code varchar(49) NOT NULL,       -- the unit stock is kept in
    dispensed_unit_code varchar(49) NOT NULL,
    active boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    lock_version bigint NOT NULL DEFAULT 0,
    CONSTRAINT item_code_not_blank CHECK (btrim(code) <> ''),
    CONSTRAINT item_name_en_not_blank CHECK (btrim(name_en) <> '')
);

CREATE TABLE pharmacy.item_unit_conversion (
    item_id bigint NOT NULL REFERENCES pharmacy.item (id),
    unit_code varchar(49) NOT NULL REFERENCES pharmacy.unit (code),
    factor_to_base numeric(12,3) NOT NULL,     -- 1 of this unit = factor base units
    PRIMARY KEY (item_id, unit_code),
    CONSTRAINT item_unit_conversion_factor_positive CHECK (factor_to_base > 0 AND factor_to_base <> 'NaN')
);
CREATE INDEX item_unit_conversion_unit_code_idx ON pharmacy.item_unit_conversion (unit_code);

-- Every default unit has a factor. Deferred: an item and its conversions are saved together.
ALTER TABLE pharmacy.item
    ADD CONSTRAINT item_bought_unit_fk FOREIGN KEY (id, bought_unit_code)
        REFERENCES pharmacy.item_unit_conversion (item_id, unit_code) DEFERRABLE INITIALLY DEFERRED,
    ADD CONSTRAINT item_base_unit_fk FOREIGN KEY (id, base_unit_code)
        REFERENCES pharmacy.item_unit_conversion (item_id, unit_code) DEFERRABLE INITIALLY DEFERRED,
    ADD CONSTRAINT item_dispensed_unit_fk FOREIGN KEY (id, dispensed_unit_code)
        REFERENCES pharmacy.item_unit_conversion (item_id, unit_code) DEFERRABLE INITIALLY DEFERRED;

-- A lot at one location. "Expired" is not a state: it follows from expiry_date.
CREATE TABLE pharmacy.lot (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    item_id bigint NOT NULL REFERENCES pharmacy.item (id),
    location_code varchar(50) NOT NULL REFERENCES pharmacy.stock_location (code),
    lot_no varchar(60) NOT NULL,
    expiry_date date NOT NULL,
    state varchar(20) NOT NULL,                -- no default: raw lots start in QUARANTINE
    unit_cost numeric(14,4),                   -- LKR per base unit (per g or ml); null = not known
    source_type varchar(50) NOT NULL,
    source_id varchar(100) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    lock_version bigint NOT NULL DEFAULT 0,
    CONSTRAINT lot_id_item_key UNIQUE (id, item_id),
    CONSTRAINT lot_lot_no_not_blank CHECK (btrim(lot_no) <> ''),
    CONSTRAINT lot_source_type_not_blank CHECK (btrim(source_type) <> ''),
    CONSTRAINT lot_source_id_not_blank CHECK (btrim(source_id) <> ''),
    CONSTRAINT lot_state CHECK (state IN ('QUARANTINE', 'AVAILABLE', 'BLOCKED', 'REJECTED')),
    CONSTRAINT lot_unit_cost_not_negative CHECK (unit_cost >= 0 AND unit_cost <> 'NaN')
);
CREATE UNIQUE INDEX lot_number_key ON pharmacy.lot (item_id, location_code, lower(lot_no));
CREATE INDEX lot_fefo_idx ON pharmacy.lot (item_id, location_code, expiry_date);
CREATE INDEX lot_location_code_idx ON pharmacy.lot (location_code);

CREATE TABLE pharmacy.stock_balance (
    lot_id bigint PRIMARY KEY REFERENCES pharmacy.lot (id),
    on_hand numeric(12,3) NOT NULL DEFAULT 0,
    CONSTRAINT stock_balance_on_hand_not_negative CHECK (on_hand >= 0 AND on_hand <> 'NaN')
);

CREATE TABLE pharmacy.stock_ledger (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    lot_id bigint NOT NULL REFERENCES pharmacy.lot (id),
    movement_type varchar(30) NOT NULL,
    qty numeric(12,3) NOT NULL,                -- signed, base unit
    ref_type varchar(50) NOT NULL,
    ref_id varchar(100) NOT NULL,
    reverses_id bigint UNIQUE REFERENCES pharmacy.stock_ledger (id),
    user_id varchar(100) NOT NULL,
    event_at timestamptz NOT NULL,
    entered_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT stock_ledger_ref_type_not_blank CHECK (btrim(ref_type) <> ''),
    CONSTRAINT stock_ledger_ref_id_not_blank CHECK (btrim(ref_id) <> ''),
    CONSTRAINT stock_ledger_user_id_not_blank CHECK (btrim(user_id) <> ''),
    CONSTRAINT stock_ledger_movement_type CHECK (movement_type IN
        ('RECEIPT', 'TRANSFER_OUT', 'TRANSFER_IN', 'DISPENSE', 'SALE', 'PATIENT_RETURN', 'SUPPLIER_RETURN',
         'WRITE_OFF', 'COUNT_ADJUSTMENT', 'PRODUCTION_CONSUME', 'PRODUCTION_PRODUCE', 'MAR_USE', 'WARD_ISSUE',
         'WARD_RETURN')),
    CONSTRAINT stock_ledger_qty_not_zero CHECK (qty <> 0 AND qty <> 'NaN'),
    -- COUNT_ADJUSTMENT, WARD_ISSUE and WARD_RETURN may go either way; a reversal has the opposite sign.
    CONSTRAINT stock_ledger_qty_sign CHECK (reverses_id IS NOT NULL OR CASE
        WHEN movement_type IN ('RECEIPT', 'TRANSFER_IN', 'PATIENT_RETURN', 'PRODUCTION_PRODUCE') THEN qty > 0
        WHEN movement_type IN ('TRANSFER_OUT', 'DISPENSE', 'SALE', 'SUPPLIER_RETURN', 'WRITE_OFF',
                               'PRODUCTION_CONSUME', 'MAR_USE') THEN qty < 0
        ELSE true END)
);
CREATE INDEX stock_ledger_lot_id_idx ON pharmacy.stock_ledger (lot_id, id);
CREATE INDEX stock_ledger_ref_idx ON pharmacy.stock_ledger (ref_type, ref_id);

CREATE TABLE pharmacy.transfer (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    transfer_no varchar(60) NOT NULL UNIQUE,
    from_location_code varchar(50) NOT NULL REFERENCES pharmacy.stock_location (code),
    to_location_code varchar(50) NOT NULL REFERENCES pharmacy.stock_location (code),
    status varchar(20) NOT NULL DEFAULT 'REQUESTED',
    reject_reason varchar(500),
    requested_by varchar(100) NOT NULL,
    requested_at timestamptz NOT NULL DEFAULT now(),
    issued_by varchar(100),
    issued_at timestamptz,
    received_by varchar(100),
    received_at timestamptz,
    lock_version bigint NOT NULL DEFAULT 0,
    CONSTRAINT transfer_transfer_no_not_blank CHECK (btrim(transfer_no) <> ''),
    CONSTRAINT transfer_requested_by_not_blank CHECK (btrim(requested_by) <> ''),
    CONSTRAINT transfer_issued_by_not_blank CHECK (btrim(issued_by) <> ''),
    CONSTRAINT transfer_received_by_not_blank CHECK (btrim(received_by) <> ''),
    CONSTRAINT transfer_two_locations CHECK (from_location_code <> to_location_code),
    CONSTRAINT transfer_status CHECK (status IN
        ('REQUESTED', 'PART_ISSUED', 'ISSUED', 'RECEIVED', 'REJECTED', 'CANCELLED')),
    CONSTRAINT transfer_rejected_has_reason CHECK (status <> 'REJECTED'
        OR (reject_reason IS NOT NULL AND btrim(reject_reason) <> '')),
    -- REJECTED may be with or without an issue (AHMS-105).
    CONSTRAINT transfer_issued_has_who CHECK ((issued_by IS NULL) = (issued_at IS NULL)
        AND (status NOT IN ('PART_ISSUED', 'ISSUED', 'RECEIVED') OR issued_at IS NOT NULL)
        AND (status NOT IN ('REQUESTED', 'CANCELLED') OR issued_at IS NULL)),
    CONSTRAINT transfer_received_has_who CHECK ((received_by IS NULL) = (received_at IS NULL)
        AND (status = 'RECEIVED') = (received_at IS NOT NULL))
);
CREATE INDEX transfer_from_location_code_idx ON pharmacy.transfer (from_location_code, status);
CREATE INDEX transfer_to_location_code_idx ON pharmacy.transfer (to_location_code, status);

CREATE TABLE pharmacy.transfer_line (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    transfer_id bigint NOT NULL REFERENCES pharmacy.transfer (id),
    item_id bigint NOT NULL REFERENCES pharmacy.item (id),
    qty_requested numeric(12,3) NOT NULL,      -- base unit
    CONSTRAINT transfer_line_item_key UNIQUE (transfer_id, item_id),
    CONSTRAINT transfer_line_id_item_key UNIQUE (id, item_id),
    CONSTRAINT transfer_line_qty_positive CHECK (qty_requested > 0 AND qty_requested <> 'NaN')
);
CREATE INDEX transfer_line_item_id_idx ON pharmacy.transfer_line (item_id);

-- Drawn lots. item_id is repeated so the lot must be of the requested item.
CREATE TABLE pharmacy.transfer_line_lot (
    transfer_line_id bigint NOT NULL,
    lot_id bigint NOT NULL,
    item_id bigint NOT NULL,
    qty_issued numeric(12,3) NOT NULL,
    qty_received numeric(12,3),                -- null until the receiver confirms
    qty_damaged numeric(12,3),                 -- part of qty_received
    PRIMARY KEY (transfer_line_id, lot_id),
    CONSTRAINT transfer_line_lot_line_fk FOREIGN KEY (transfer_line_id, item_id)
        REFERENCES pharmacy.transfer_line (id, item_id),
    CONSTRAINT transfer_line_lot_lot_fk FOREIGN KEY (lot_id, item_id) REFERENCES pharmacy.lot (id, item_id),
    CONSTRAINT transfer_line_lot_issued_positive CHECK (qty_issued > 0 AND qty_issued <> 'NaN'),
    CONSTRAINT transfer_line_lot_received CHECK ((qty_received IS NULL) = (qty_damaged IS NULL)
        AND qty_received BETWEEN 0 AND qty_issued AND qty_damaged BETWEEN 0 AND qty_received)
);
CREATE INDEX transfer_line_lot_lot_id_idx ON pharmacy.transfer_line_lot (lot_id, item_id);

CREATE TABLE pharmacy.stock_count (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    location_code varchar(50) NOT NULL REFERENCES pharmacy.stock_location (code),
    status varchar(20) NOT NULL DEFAULT 'OPEN',
    started_by varchar(100) NOT NULL,
    started_at timestamptz NOT NULL DEFAULT now(),
    approved_by varchar(100),                  -- null when within tolerance
    approved_at timestamptz,
    lock_version bigint NOT NULL DEFAULT 0,
    CONSTRAINT stock_count_started_by_not_blank CHECK (btrim(started_by) <> ''),
    CONSTRAINT stock_count_approved_by_not_blank CHECK (btrim(approved_by) <> ''),
    CONSTRAINT stock_count_status CHECK (status IN ('OPEN', 'AWAITING_APPROVAL', 'POSTED', 'CANCELLED')),
    CONSTRAINT stock_count_approval CHECK ((approved_by IS NULL) = (approved_at IS NULL)
        AND (approved_at IS NULL OR status = 'POSTED'))
);
CREATE INDEX stock_count_location_code_idx ON pharmacy.stock_count (location_code, status);

CREATE TABLE pharmacy.stock_count_line (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    stock_count_id bigint NOT NULL REFERENCES pharmacy.stock_count (id),
    lot_id bigint NOT NULL REFERENCES pharmacy.lot (id),
    qty_expected numeric(12,3) NOT NULL,
    qty_counted numeric(12,3),                 -- null = not counted yet
    difference_reason_code varchar(49),        -- core list count_difference_reason
    CONSTRAINT stock_count_line_lot_key UNIQUE (stock_count_id, lot_id),
    CONSTRAINT stock_count_line_qty_not_negative CHECK (qty_expected >= 0 AND qty_counted >= 0
        AND qty_expected <> 'NaN' AND qty_counted <> 'NaN')
);
CREATE INDEX stock_count_line_lot_id_idx ON pharmacy.stock_count_line (lot_id);

-- A new base unit or code would change what every past quantity means.
CREATE FUNCTION pharmacy.item_protect() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.code <> OLD.code OR NEW.base_unit_code <> OLD.base_unit_code THEN
        RAISE EXCEPTION 'the code and base unit of an item cannot change' USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER item_protect BEFORE UPDATE ON pharmacy.item
    FOR EACH ROW EXECUTE FUNCTION pharmacy.item_protect();

CREATE FUNCTION pharmacy.item_unit_conversion_check() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.factor_to_base <> 1
            AND NEW.unit_code = (SELECT base_unit_code FROM pharmacy.item WHERE id = NEW.item_id) THEN
        RAISE EXCEPTION 'the base unit of an item has factor 1' USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER item_unit_conversion_check BEFORE INSERT OR UPDATE ON pharmacy.item_unit_conversion
    FOR EACH ROW EXECUTE FUNCTION pharmacy.item_unit_conversion_check();

CREATE FUNCTION pharmacy.lot_protect() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF (NEW.item_id, NEW.location_code, NEW.lot_no, NEW.expiry_date, NEW.source_type, NEW.source_id)
            IS DISTINCT FROM
            (OLD.item_id, OLD.location_code, OLD.lot_no, OLD.expiry_date, OLD.source_type, OLD.source_id) THEN
        RAISE EXCEPTION 'the identity, expiry and source of a lot cannot change'
            USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER lot_protect BEFORE UPDATE ON pharmacy.lot
    FOR EACH ROW EXECUTE FUNCTION pharmacy.lot_protect();

-- Every lot has a balance row, so the ledger trigger only updates. An upsert would fail: PostgreSQL checks the
-- not-negative CHECK on the proposed row before it handles the conflict.
CREATE FUNCTION pharmacy.lot_open_balance() RETURNS trigger LANGUAGE plpgsql
    SECURITY DEFINER SET search_path = pharmacy, pg_temp AS $$
BEGIN
    INSERT INTO pharmacy.stock_balance (lot_id) VALUES (NEW.id);
    RETURN NULL;
END $$;
CREATE TRIGGER lot_open_balance AFTER INSERT ON pharmacy.lot
    FOR EACH ROW EXECUTE FUNCTION pharmacy.lot_open_balance();

CREATE FUNCTION pharmacy.stock_ledger_apply() RETURNS trigger LANGUAGE plpgsql
    SECURITY DEFINER SET search_path = pharmacy, pg_temp AS $$
BEGIN
    IF NEW.reverses_id IS NOT NULL AND NOT EXISTS (
            SELECT 1 FROM pharmacy.stock_ledger o
            WHERE o.id = NEW.reverses_id AND o.reverses_id IS NULL AND o.lot_id = NEW.lot_id
              AND o.movement_type = NEW.movement_type AND o.qty = -NEW.qty) THEN
        RAISE EXCEPTION 'a reversal does not match the movement it reverses' USING ERRCODE = 'restrict_violation';
    END IF;
    UPDATE pharmacy.stock_balance SET on_hand = on_hand + NEW.qty WHERE lot_id = NEW.lot_id;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'lot % has no balance row', NEW.lot_id USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NULL;
END $$;
CREATE TRIGGER stock_ledger_apply AFTER INSERT ON pharmacy.stock_ledger
    FOR EACH ROW EXECUTE FUNCTION pharmacy.stock_ledger_apply();
-- Both run as the owner. Without this any role could attach one to a table of its own and write the balance.
-- The triggers above still fire for a caller without EXECUTE.
REVOKE EXECUTE ON FUNCTION pharmacy.lot_open_balance(), pharmacy.stock_ledger_apply() FROM PUBLIC;

CREATE FUNCTION pharmacy.stock_ledger_protect() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'pharmacy.stock_ledger is append-only' USING ERRCODE = 'restrict_violation';
END $$;
CREATE TRIGGER stock_ledger_protect BEFORE UPDATE OR DELETE ON pharmacy.stock_ledger
    FOR EACH ROW EXECUTE FUNCTION pharmacy.stock_ledger_protect();
CREATE TRIGGER stock_ledger_no_truncate BEFORE TRUNCATE ON pharmacy.stock_ledger
    FOR EACH STATEMENT EXECUTE FUNCTION pharmacy.stock_ledger_protect();
-- UPDATE stays granted: the reverses_id foreign key locks rows FOR KEY SHARE, which needs it.
REVOKE DELETE, TRUNCATE ON pharmacy.stock_ledger FROM PUBLIC, CURRENT_USER;

-- Depth 1 is a direct statement; the ledger and lot triggers write at depth 2. Any trigger passes this check, so it
-- only stops mistakes: the two functions above run as the owner, and the application's role needs (and must be given)
-- no write right on stock_balance.
CREATE FUNCTION pharmacy.stock_balance_protect() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'TRUNCATE' OR pg_trigger_depth() = 1 THEN
        RAISE EXCEPTION 'stock on hand changes only through the ledger' USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER stock_balance_protect BEFORE INSERT OR UPDATE OR DELETE ON pharmacy.stock_balance
    FOR EACH ROW EXECUTE FUNCTION pharmacy.stock_balance_protect();
CREATE TRIGGER stock_balance_no_truncate BEFORE TRUNCATE ON pharmacy.stock_balance
    FOR EACH STATEMENT EXECUTE FUNCTION pharmacy.stock_balance_protect();

-- A count is of one place: its lines name lots there, and the place does not change.
CREATE FUNCTION pharmacy.stock_count_line_check() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF (SELECT location_code FROM pharmacy.lot WHERE id = NEW.lot_id)
            <> (SELECT location_code FROM pharmacy.stock_count WHERE id = NEW.stock_count_id) THEN
        RAISE EXCEPTION 'the lot is at another location than the count' USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER stock_count_line_check BEFORE INSERT OR UPDATE ON pharmacy.stock_count_line
    FOR EACH ROW EXECUTE FUNCTION pharmacy.stock_count_line_check();

CREATE FUNCTION pharmacy.stock_count_protect() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.location_code <> OLD.location_code THEN
        RAISE EXCEPTION 'the location of a count cannot change' USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER stock_count_protect BEFORE UPDATE ON pharmacy.stock_count
    FOR EACH ROW EXECUTE FUNCTION pharmacy.stock_count_protect();
