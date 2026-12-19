-- AHMS-239: usernames are unique whatever their case, so "Admin" and "admin" cannot both exist.
-- The new unique index on lower(username) also rejects exact duplicates, so the old
-- case-sensitive constraint from V003 is dropped. If case-only duplicates already exist,
-- CREATE UNIQUE INDEX fails and the migration stops; nothing is merged silently.
CREATE UNIQUE INDEX app_user_username_lower_key ON core.app_user (lower(username));

ALTER TABLE core.app_user DROP CONSTRAINT app_user_username_key;
