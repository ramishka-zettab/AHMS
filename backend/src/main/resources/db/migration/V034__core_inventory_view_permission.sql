-- View pharmacy counter stock (AHMS-133): the key, and its grant to a PHARMACIST role that already exists.
-- R__core_role_defaults.sql grants only to roles it creates, so an existing installation gets the key here. On an empty
-- database there is no role yet and the seeds do it. Never changes another grant.
INSERT INTO core.permission (key, description, area)
VALUES ('inventory.view', 'View pharmacy counter stock, batches and stock alerts', 'pharmacy')
ON CONFLICT (key) DO NOTHING;

INSERT INTO core.role_permission (role_id, permission_id, limited)
SELECT r.id, p.id, false
FROM core.role r
JOIN core.permission p ON p.key = 'inventory.view'
WHERE r.code = 'PHARMACIST'
ON CONFLICT DO NOTHING;
