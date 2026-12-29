-- Reports area (AHMS-146): the key, and its grant to the default roles that already exist.
-- R__core_role_defaults.sql grants only to roles it creates, so an existing installation gets the key here. On an empty
-- database there is no role yet and the seeds do it. Never changes another grant.
INSERT INTO core.permission (key, description, area)
VALUES ('report.view', 'Open the reports area; each report also needs its own permission', 'reports')
ON CONFLICT (key) DO NOTHING;

INSERT INTO core.role_permission (role_id, permission_id, limited)
SELECT r.id, p.id, false
FROM core.role r
JOIN core.permission p ON p.key = 'report.view'
WHERE r.code IN ('ADMIN', 'PHARMACIST', 'CASHIER', 'STORE1_KEEPER', 'STORE2_KEEPER')
ON CONFLICT DO NOTHING;
