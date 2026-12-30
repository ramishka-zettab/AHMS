-- Patient documents (AHMS-63): the two keys, and their grant to the default roles that already exist.
-- R__core_role_defaults.sql grants only to roles it creates, so an existing installation gets them here. On an empty
-- database there is no role yet and the seeds do it. Never changes another grant.
INSERT INTO core.permission (key, description, area)
VALUES ('patient.document.view', 'List and download a patient''s documents', 'patient'),
       ('patient.document.upload', 'Add a document to a patient''s record', 'patient')
ON CONFLICT (key) DO NOTHING;

INSERT INTO core.role_permission (role_id, permission_id, limited)
SELECT r.id, p.id, false
FROM core.role r
JOIN core.permission p ON p.key IN ('patient.document.view', 'patient.document.upload')
WHERE r.code IN ('RECEPTION', 'DOCTOR')
ON CONFLICT DO NOTHING;
