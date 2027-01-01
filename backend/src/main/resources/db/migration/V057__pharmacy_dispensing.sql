-- AHMS-121: what was dispensed against a prescription. A dispensing is never changed or deleted. Holds no price;
-- stock moves in pharmacy.stock_ledger. Line quantities are in the item's base unit.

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
    -- The prescription is in the medicine's dispensed unit, the line in its base unit. The factor is the one the
    -- prescription was saved with (V058), so a later change of the catalogue's units does not move the limit.
    IF EXISTS (SELECT 1 FROM clinical.prescription_line p
            WHERE p.prescription_id = NEW.prescription_id AND p.line_no = NEW.line_no
              AND NEW.qty + coalesce((SELECT sum(l.qty) FROM pharmacy.dispensing_line l
                    WHERE l.prescription_id = NEW.prescription_id AND l.line_no = NEW.line_no), 0)
                  > p.qty * p.factor_to_base) THEN
        RAISE EXCEPTION 'more than was prescribed' USING ERRCODE = 'restrict_violation';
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

-- UPDATE stays granted on dispensing: the foreign key from its lines locks the row FOR KEY SHARE, which needs it. The
-- triggers above refuse every real update.
REVOKE DELETE, TRUNCATE ON pharmacy.dispensing, pharmacy.dispensing_line FROM PUBLIC, CURRENT_USER;
REVOKE UPDATE ON pharmacy.dispensing_line FROM PUBLIC, CURRENT_USER;
