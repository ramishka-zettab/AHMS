-- Approving a stock count above tolerance (AHMS-109, Q25): the key, and its grant to an ADMIN role that already
-- exists. R__core_role_defaults.sql grants only to roles it creates. On an empty database there is no role yet and the
-- seeds do it. Never changes another grant.
INSERT INTO core.permission (key, description, area)
VALUES ('stock.count.approve', 'Approve a stock count whose difference is above tolerance', 'stores')
ON CONFLICT (key) DO NOTHING;

INSERT INTO core.role_permission (role_id, permission_id, limited)
SELECT r.id, p.id, false
FROM core.role r
JOIN core.permission p ON p.key = 'stock.count.approve'
WHERE r.code = 'ADMIN'
ON CONFLICT DO NOTHING;
