-- Role builder (AHMS-141): store access on a role, data-scope text per role, and optimistic locking.
-- The script fails, and changes nothing, if two roles already have names that differ only in case.

ALTER TABLE core.role
    ADD COLUMN can_see      text,
    ADD COLUMN cannot_see   text,
    ADD COLUMN lock_version bigint NOT NULL DEFAULT 0;

CREATE UNIQUE INDEX role_name_lower_key ON core.role (lower(name));

-- A user's level at a store is the higher of this and core.user_store_scope. No row means NONE.
CREATE TABLE core.role_store_scope (
    role_id       bigint      NOT NULL REFERENCES core.role (id) ON DELETE CASCADE,
    location_code varchar(50) NOT NULL,
    level         varchar(10) NOT NULL,
    PRIMARY KEY (role_id, location_code),
    CONSTRAINT role_store_scope_level CHECK (level IN ('VIEW', 'FULL'))
);
