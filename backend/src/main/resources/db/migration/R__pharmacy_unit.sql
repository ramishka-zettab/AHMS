-- Stock engine (AHMS-72): registers the unit codes of the stock_unit reference list. Inserts only what is missing.
-- Runs after R__core_reference_data (repeatable scripts run in description order).
-- The placeholder below changes the checksum, so this runs at every start and picks up units added since:
-- ${flyway:timestamp}
INSERT INTO pharmacy.unit (code)
SELECT i.code FROM core.ref_item i JOIN core.ref_list l ON l.id = i.list_id WHERE l.list_key = 'stock_unit'
ON CONFLICT (code) DO NOTHING;
