-- Stock engine (AHMS-72): the locations named in the system plan. Inserts only what is missing.
INSERT INTO pharmacy.stock_location (code, label_en) VALUES
    ('PH', 'Pharmacy counter'),
    ('S1', 'Head Office store'),
    ('S2', 'Manufacturing store')
ON CONFLICT (code) DO NOTHING;
