-- Audit log: append-only, each row hashed together with the previous row's hash (AHMS-131).
-- Rows are inserted by AuditService only. "user" is a reserved word, so the column is user_id.
-- details holds references only (ids, codes), never names or other personal data: rows can never be removed.

CREATE TABLE audit.audit_event (
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    at          timestamptz  NOT NULL,
    user_id     varchar(100) NOT NULL,
    device_id   varchar(100),
    ip_address  varchar(45),            -- longest textual IPv6 address
    action      varchar(100) NOT NULL,
    entity      varchar(100) NOT NULL,
    entity_id   varchar(100),
    before_hash char(64),
    after_hash  char(64),
    details     json,                   -- json, not jsonb: the stored text is exactly what was hashed
    prev_hash   char(64)     NOT NULL,
    hash        char(64)     NOT NULL UNIQUE,
    CONSTRAINT audit_event_before_hash_format CHECK (before_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT audit_event_after_hash_format  CHECK (after_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT audit_event_prev_hash_format   CHECK (prev_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT audit_event_hash_format        CHECK (hash ~ '^[0-9a-f]{64}$')
);

-- Append-only, enforced twice. Triggers stop UPDATE, DELETE and TRUNCATE even for a superuser, who ignores
-- privileges (the local Docker and test users are superusers). The REVOKE below removes the same rights from the
-- table owner (the role the app uses today) and from everyone else. A separate non-owner app role is AHMS-45.
CREATE FUNCTION audit.reject_audit_event_change() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'audit.audit_event is append-only: % is not allowed', TG_OP;
END;
$$;

CREATE TRIGGER audit_event_no_update_delete
    BEFORE UPDATE OR DELETE ON audit.audit_event
    FOR EACH ROW EXECUTE FUNCTION audit.reject_audit_event_change();

CREATE TRIGGER audit_event_no_truncate
    BEFORE TRUNCATE ON audit.audit_event
    FOR EACH STATEMENT EXECUTE FUNCTION audit.reject_audit_event_change();

REVOKE UPDATE, DELETE, TRUNCATE ON audit.audit_event FROM PUBLIC, CURRENT_USER;
