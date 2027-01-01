-- Head Office store item list (AHMS-142): how Store 1 counts a catalogue item. Holds no stock.

CREATE TABLE pharmacy.store1_item (
    item_id bigint PRIMARY KEY REFERENCES pharmacy.item (id),
    unit_code varchar(50) NOT NULL REFERENCES pharmacy.unit (code),
    carton_size numeric(12,3) NOT NULL,        -- how many of unit_code are in one carton
    CONSTRAINT store1_item_carton_size_positive CHECK (carton_size > 0 AND carton_size <> 'NaN')
);
CREATE INDEX store1_item_unit_code_idx ON pharmacy.store1_item (unit_code);
