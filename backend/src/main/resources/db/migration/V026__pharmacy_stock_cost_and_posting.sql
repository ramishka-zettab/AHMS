-- Ledger service (AHMS-75): average cost per item and location, and safe retries of a stock posting.
-- The two ledger columns are NOT NULL with no default, so this script stops if stock_ledger already holds rows
-- (nothing wrote to it before the service).

-- Moving average cost of an item at one location. The row is also what a posting locks first.
CREATE TABLE pharmacy.stock_cost (
    item_id bigint NOT NULL REFERENCES pharmacy.item (id),
    location_code varchar(50) NOT NULL REFERENCES pharmacy.stock_location (code),
    average_cost numeric(14,4),                -- LKR per base unit; null = not known
    PRIMARY KEY (item_id, location_code),
    CONSTRAINT stock_cost_average_not_negative CHECK (average_cost >= 0 AND average_cost <> 'NaN')
);
CREATE INDEX stock_cost_location_code_idx ON pharmacy.stock_cost (location_code);

ALTER TABLE pharmacy.stock_ledger
    ADD COLUMN unit_cost numeric(14,4),        -- LKR per base unit, as at posting; null = not known
    ADD COLUMN posting_key varchar(100) NOT NULL,
    ADD COLUMN line_no integer NOT NULL,
    ADD CONSTRAINT stock_ledger_unit_cost_not_negative CHECK (unit_cost >= 0 AND unit_cost <> 'NaN'),
    ADD CONSTRAINT stock_ledger_posting_key_not_blank CHECK (btrim(posting_key) <> ''),
    ADD CONSTRAINT stock_ledger_line_no_positive CHECK (line_no > 0),
    ADD CONSTRAINT stock_ledger_posting_key UNIQUE (posting_key, line_no);
