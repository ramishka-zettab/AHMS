-- Raw materials of the manufacturing store (AHMS-21): what a raw material adds to a stock item. Bundle and piece
-- weights are not here: they are the item's unit conversions (pharmacy.item_unit_conversion).

CREATE TABLE pharmacy.raw_material (
    item_id bigint PRIMARY KEY REFERENCES pharmacy.item (id),
    kind_code varchar(49) NOT NULL,            -- core list raw_material_kind
    reorder_level numeric(12,3),               -- base unit; null = not set
    CONSTRAINT raw_material_reorder_level_not_negative CHECK (reorder_level >= 0 AND reorder_level <> 'NaN')
);

-- The base unit of an item never changes (item_protect), so checking when the row is written is enough.
CREATE FUNCTION pharmacy.raw_material_check() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF (SELECT base_unit_code FROM pharmacy.item WHERE id = NEW.item_id) NOT IN ('G', 'ML') THEN
        RAISE EXCEPTION 'a raw material is stored in G or ML' USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER raw_material_check BEFORE INSERT OR UPDATE ON pharmacy.raw_material
    FOR EACH ROW EXECUTE FUNCTION pharmacy.raw_material_check();
