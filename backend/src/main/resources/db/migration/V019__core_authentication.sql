-- Authentication (AHMS-123): passwords, server-side sessions and one-time password reset links.
-- Passwords are stored as Argon2id hashes and tokens as SHA-256, never as they are. New tables only: no existing
-- row is changed.

CREATE TABLE core.user_credential (
    user_id             bigint       PRIMARY KEY REFERENCES core.app_user (id) ON DELETE CASCADE,
    password_hash       varchar(255) NOT NULL,
    password_changed_at timestamptz  NOT NULL,
    failed_attempts     integer      NOT NULL DEFAULT 0,          -- wrong passwords in a row
    CONSTRAINT user_credential_password_hash_not_blank CHECK (btrim(password_hash) <> ''),
    CONSTRAINT user_credential_failed_attempts CHECK (failed_attempts >= 0)
);

-- One row per sign-in. A session is live while ended_at is null and it was seen within the idle timeout.
CREATE TABLE core.auth_session (
    id           uuid        PRIMARY KEY,
    user_id      bigint      NOT NULL REFERENCES core.app_user (id) ON DELETE CASCADE,
    refresh_hash char(64)    NOT NULL UNIQUE,
    created_at   timestamptz NOT NULL,
    last_seen_at timestamptz NOT NULL,
    ended_at     timestamptz,
    end_reason   varchar(20),
    CONSTRAINT auth_session_refresh_hash_hex CHECK (refresh_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT auth_session_end_reason CHECK (end_reason IN ('LOGOUT', 'TOKEN_REUSE', 'PASSWORD_RESET')),
    CONSTRAINT auth_session_ended CHECK ((ended_at IS NULL) = (end_reason IS NULL))
);

CREATE INDEX auth_session_user_id_idx ON core.auth_session (user_id);

-- Refresh tokens already replaced, so that a copied one is recognised when it comes back.
CREATE TABLE core.auth_used_refresh_token (
    token_hash char(64)    PRIMARY KEY,
    session_id uuid        NOT NULL REFERENCES core.auth_session (id) ON DELETE CASCADE,
    used_at    timestamptz NOT NULL,
    CONSTRAINT auth_used_refresh_token_hash_hex CHECK (token_hash ~ '^[0-9a-f]{64}$')
);

CREATE INDEX auth_used_refresh_token_session_id_idx ON core.auth_used_refresh_token (session_id);

CREATE TABLE core.password_reset (
    id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id      bigint       NOT NULL REFERENCES core.app_user (id) ON DELETE CASCADE,
    token_hash   char(64)     NOT NULL UNIQUE,
    created_by   varchar(100) NOT NULL,
    created_at   timestamptz  NOT NULL,
    expires_at   timestamptz  NOT NULL,
    used_at      timestamptz,
    cancelled_at timestamptz,
    CONSTRAINT password_reset_token_hash_hex CHECK (token_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT password_reset_expiry CHECK (expires_at > created_at)
);

CREATE INDEX password_reset_user_id_idx ON core.password_reset (user_id);
-- One open link per user: a new one cancels the earlier one.
CREATE UNIQUE INDEX password_reset_one_open_key ON core.password_reset (user_id)
    WHERE used_at IS NULL AND cancelled_at IS NULL;
