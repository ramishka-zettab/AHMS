-- Identity: users, roles, permissions and per-user store scope (AHMS-118).
-- Permission keys and default grants are seeded by the repeatable scripts R__core_permission_catalogue.sql
-- and R__core_role_defaults.sql, so admin changes to grants are never overwritten.
-- Sign-in credentials and tokens are not stored here: they arrive with the authentication task.

CREATE TABLE core.app_user (
    id              bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    username        varchar(100) NOT NULL UNIQUE,
    display_name    varchar(200) NOT NULL,
    status          varchar(20)  NOT NULL DEFAULT 'ACTIVE',
    mfa_enabled     boolean      NOT NULL DEFAULT false,
    last_sign_in_at timestamptz,
    created_at      timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT app_user_status CHECK (status IN ('ACTIVE', 'LOCKED', 'DISABLED'))
);

CREATE TABLE core.role (
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    code        varchar(50)  NOT NULL UNIQUE,
    name        varchar(100) NOT NULL,
    description text,
    created_at  timestamptz  NOT NULL DEFAULT now()
);

CREATE TABLE core.permission (
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    key         varchar(100) NOT NULL UNIQUE,
    description text         NOT NULL,
    area        varchar(50)  NOT NULL,
    -- dotted lowercase segments, e.g. patient.view or store1.receive
    CONSTRAINT permission_key_format CHECK (key ~ '^[a-z][a-z0-9_]*(\.[a-z0-9_]+)+$')
);

-- limited = true is the half-filled grant in the plan matrix; what it means per role is in docs/security/data-scope.md.
CREATE TABLE core.role_permission (
    role_id       bigint  NOT NULL REFERENCES core.role (id) ON DELETE CASCADE,
    permission_id bigint  NOT NULL REFERENCES core.permission (id) ON DELETE CASCADE,
    limited       boolean NOT NULL DEFAULT false,
    PRIMARY KEY (role_id, permission_id)
);

-- A user can hold several roles; the grants of all roles add up.
CREATE TABLE core.user_role (
    user_id bigint NOT NULL REFERENCES core.app_user (id) ON DELETE CASCADE,
    role_id bigint NOT NULL REFERENCES core.role (id) ON DELETE CASCADE,
    PRIMARY KEY (user_id, role_id)
);

-- location_code has no foreign key yet: stock locations arrive with the stock engine module.
CREATE TABLE core.user_store_scope (
    user_id       bigint      NOT NULL REFERENCES core.app_user (id) ON DELETE CASCADE,
    location_code varchar(50) NOT NULL,
    level         varchar(10) NOT NULL,
    PRIMARY KEY (user_id, location_code),
    CONSTRAINT user_store_scope_level CHECK (level IN ('NONE', 'VIEW', 'FULL'))
);

CREATE INDEX user_role_role_id_idx ON core.user_role (role_id);
CREATE INDEX role_permission_permission_id_idx ON core.role_permission (permission_id);
