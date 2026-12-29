-- Medicine catalogue (AHMS-80): reference cost, selling price and reorder levels for stock items.
-- Holds no stock: quantities still change only through pharmacy.stock_ledger. Existing items are not changed.

-- LKR per dispensing unit. Null for items that are not sold as medicines (raw materials, store items).
ALTER TABLE pharmacy.item
    ADD COLUMN cost_price numeric(14,4),
    ADD COLUMN sale_price numeric(14,2),
    ADD CONSTRAINT item_cost_price_positive CHECK (cost_price > 0 AND cost_price <> 'NaN'),
    ADD CONSTRAINT item_sale_price_not_below_cost CHECK (sale_price >= cost_price AND sale_price <> 'NaN');

-- A medicine (an item with a form) has a name of its own. Raw materials are outside this rule.
CREATE UNIQUE INDEX item_medicine_name_key ON pharmacy.item (lower(name_en)) WHERE form_code IS NOT NULL;

-- In the item's base unit, one per place that keeps the item.
CREATE TABLE pharmacy.item_reorder_level (
    item_id bigint NOT NULL REFERENCES pharmacy.item (id),
    location_code varchar(50) NOT NULL REFERENCES pharmacy.stock_location (code),
    reorder_level numeric(12,3) NOT NULL,
    PRIMARY KEY (item_id, location_code),
    CONSTRAINT item_reorder_level_not_negative CHECK (reorder_level >= 0 AND reorder_level <> 'NaN')
);
CREATE INDEX item_reorder_level_location_code_idx ON pharmacy.item_reorder_level (location_code);

-- Once stock or a transfer refers to an item, its form says what those records are about.
CREATE FUNCTION pharmacy.item_form_protect() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.form_code IS DISTINCT FROM OLD.form_code AND (
            EXISTS (SELECT 1 FROM pharmacy.lot WHERE item_id = NEW.id)
            OR EXISTS (SELECT 1 FROM pharmacy.transfer_line WHERE item_id = NEW.id)) THEN
        RAISE EXCEPTION 'the form of an item cannot change after first use' USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER item_form_protect BEFORE UPDATE ON pharmacy.item
    FOR EACH ROW EXECUTE FUNCTION pharmacy.item_form_protect();
