-- Doctor's own OPD queue (AHMS-139): the key, and its grant to a DOCTOR role that already exists.
-- R__core_role_defaults.sql grants only to roles it creates, so an existing installation gets the key here. On an empty
-- database there is no role yet and the seeds do it. Never changes another grant.
INSERT INTO core.permission (key, description, area)
VALUES ('queue.serve', 'Call the next patient in one''s own queue', 'patient')
ON CONFLICT (key) DO NOTHING;

INSERT INTO core.role_permission (role_id, permission_id, limited)
SELECT r.id, p.id, false
FROM core.role r
JOIN core.permission p ON p.key = 'queue.serve'
WHERE r.code = 'DOCTOR'
ON CONFLICT DO NOTHING;
