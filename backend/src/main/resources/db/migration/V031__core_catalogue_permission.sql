-- Medicine catalogue (AHMS-80): the key that maintains it, granted to the pharmacist on an existing database too.
-- R__core_role_defaults only grants to roles it creates, so it would not reach a database that already has them.
INSERT INTO core.permission (key, description, area)
VALUES ('catalogue.manage', 'Maintain the medicine catalogue and its units, and import it', 'pharmacy')
ON CONFLICT (key) DO NOTHING;

INSERT INTO core.role_permission (role_id, permission_id, limited)
SELECT r.id, p.id, false
FROM core.role r
JOIN core.permission p ON p.key = 'catalogue.manage'
WHERE r.code = 'PHARMACIST'
ON CONFLICT DO NOTHING;
