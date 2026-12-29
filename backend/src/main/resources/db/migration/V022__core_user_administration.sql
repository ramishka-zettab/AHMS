-- User administration (AHMS-137): work email, why a user is disabled, and the history of role changes. Users are
-- never deleted. Existing accounts keep their username and have no email.
ALTER TABLE core.app_user
    ADD COLUMN email varchar(100),
    ADD COLUMN disabled_reason varchar(49),
    ADD CONSTRAINT app_user_email_not_blank CHECK (email IS NULL OR btrim(email) <> ''),
    ADD CONSTRAINT app_user_disabled_reason CHECK (disabled_reason IS NULL OR status = 'DISABLED');

CREATE UNIQUE INDEX app_user_email_key ON core.app_user (lower(email));

ALTER TABLE core.auth_session
    DROP CONSTRAINT auth_session_end_reason,
    ADD CONSTRAINT auth_session_end_reason
        CHECK (end_reason IN ('LOGOUT', 'TOKEN_REUSE', 'PASSWORD_RESET', 'USER_DISABLED'));

-- The typed reason is here and not in the audit log, which must hold ids and codes only.
CREATE TABLE core.user_role_change (
    id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id    bigint       NOT NULL REFERENCES core.app_user (id),
    reason     varchar(200) NOT NULL,
    changed_by varchar(100) NOT NULL,
    changed_at timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT user_role_change_reason_length CHECK (length(btrim(reason)) >= 4)
);

CREATE INDEX user_role_change_user_id_idx ON core.user_role_change (user_id);

-- The reasons proposed before the issue listed its own (seeded by R__core_reference_data). Kept, switched off.
UPDATE core.ref_item SET active = false, updated_at = now()
 WHERE list_id = (SELECT id FROM core.ref_list WHERE list_key = 'user_disable_reason')
   AND code IN ('LEFT_ORGANISATION', 'ROLE_CHANGE', 'SECURITY', 'OTHER');

CREATE FUNCTION core.user_role_change_protect() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'core.user_role_change is history: it cannot be changed or deleted';
END
$$;

CREATE TRIGGER user_role_change_protect BEFORE UPDATE OR DELETE ON core.user_role_change
    FOR EACH ROW EXECUTE FUNCTION core.user_role_change_protect();
