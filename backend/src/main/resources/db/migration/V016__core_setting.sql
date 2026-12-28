-- Settings (AHMS-144): every limit, rate and rule an admin may change is one typed row, with its history.
-- Keys and starting values are seeded by R__core_setting.sql, which never overwrites a value.
-- This script never deletes or changes an existing row of any other table.

CREATE TABLE core.setting (
    id                         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    setting_key                varchar(80)  NOT NULL UNIQUE,
    group_code                 varchar(20)  NOT NULL,
    sort_order                 integer      NOT NULL,
    value_type                 varchar(20)  NOT NULL,
    value                      varchar(1000),             -- the value in force, as text; null = not set
    unit                       varchar(20),
    min_value                  numeric,                   -- number types: the value; TEXT, EMAIL: length;
    max_value                  numeric,                   -- TIME_LIST: number of entries
    choices                    varchar(400),              -- comma-separated
    label_en                   varchar(200) NOT NULL,
    label_si                   varchar(200),
    label_ta                   varchar(200),
    requires_clinical_approval boolean      NOT NULL DEFAULT false,
    pending_value              varchar(1000),             -- proposed, not in force until a clinician approves
    pending_by                 bigint REFERENCES core.app_user (id),   -- null on a seeded proposal
    pending_at                 timestamptz,
    source                     varchar(200),
    updated_by                 bigint REFERENCES core.app_user (id),
    updated_at                 timestamptz,
    created_at                 timestamptz  NOT NULL DEFAULT now(),
    lock_version               bigint       NOT NULL DEFAULT 0,
    CONSTRAINT setting_key_format CHECK (setting_key ~ '^[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*)+$'),
    CONSTRAINT setting_group_code CHECK (group_code IN ('HOSPITAL', 'MONEY', 'SECURITY', 'WARD', 'LIMITS', 'OFFLINE')),
    CONSTRAINT setting_value_type CHECK (value_type IN
        ('TEXT', 'EMAIL', 'INTEGER', 'DECIMAL', 'CHOICE', 'TIME_LIST', 'DOCUMENT')),
    CONSTRAINT setting_unit CHECK (unit IN
        ('PERCENT', 'MONEY', 'MINUTES', 'HOURS', 'DAYS', 'TIMES', 'CHARACTERS')),
    CONSTRAINT setting_label_en_not_blank CHECK (btrim(label_en) <> ''),
    CONSTRAINT setting_value_not_blank CHECK (btrim(value) <> '' AND btrim(pending_value) <> ''),
    CONSTRAINT setting_min_max CHECK (min_value <= max_value),
    CONSTRAINT setting_choices_only_for_choice CHECK ((value_type = 'CHOICE') = (choices IS NOT NULL)),
    CONSTRAINT setting_pending_only_clinical CHECK (pending_value IS NULL OR requires_clinical_approval),
    CONSTRAINT setting_pending_details CHECK (pending_value IS NOT NULL OR (pending_by IS NULL AND pending_at IS NULL))
);

CREATE INDEX setting_pending_by_idx ON core.setting (pending_by);
CREATE INDEX setting_updated_by_idx ON core.setting (updated_by);

-- A key is code's handle on a value: it is never removed and never changes what it means.
CREATE FUNCTION core.setting_protect() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'setting rows cannot be deleted' USING ERRCODE = 'restrict_violation';
    END IF;
    IF NEW.setting_key <> OLD.setting_key OR NEW.value_type <> OLD.value_type
       OR NEW.requires_clinical_approval <> OLD.requires_clinical_approval THEN
        RAISE EXCEPTION 'setting key, type and approval rule cannot change' USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER setting_protect BEFORE UPDATE OR DELETE ON core.setting
    FOR EACH ROW EXECUTE FUNCTION core.setting_protect();

-- Readable history of every change. The audit log holds only hashes of the values.
CREATE TABLE core.setting_history (
    id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    setting_id bigint      NOT NULL REFERENCES core.setting (id),
    action     varchar(10) NOT NULL,
    old_value  varchar(1000),          -- the value in force before
    new_value  varchar(1000),          -- the value changed to, proposed, approved or rejected
    changed_by bigint      NOT NULL REFERENCES core.app_user (id),
    changed_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT setting_history_action CHECK (action IN ('CHANGED', 'PROPOSED', 'APPROVED', 'REJECTED'))
);

CREATE INDEX setting_history_setting_id_idx ON core.setting_history (setting_id, id);
CREATE INDEX setting_history_changed_by_idx ON core.setting_history (changed_by);

CREATE FUNCTION core.setting_history_protect() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'setting_history is append-only' USING ERRCODE = 'restrict_violation';
END;
$$;

CREATE TRIGGER setting_history_protect BEFORE UPDATE OR DELETE ON core.setting_history
    FOR EACH ROW EXECUTE FUNCTION core.setting_history_protect();
CREATE TRIGGER setting_history_protect_truncate BEFORE TRUNCATE ON core.setting_history
    FOR EACH STATEMENT EXECUTE FUNCTION core.setting_history_protect();

-- [existing-installation] R__core_role_defaults.sql grants only to roles it creates, so a DOCTOR role that
-- already exists gets the new key here. On an empty database there is no role yet and the seeds do it.
INSERT INTO core.permission (key, description, area)
VALUES ('settings.clinical.approve', 'Approve clinical settings before they are used', 'admin')
ON CONFLICT (key) DO NOTHING;

INSERT INTO core.role_permission (role_id, permission_id, limited)
SELECT r.id, p.id, false
FROM core.role r
JOIN core.permission p ON p.key = 'settings.clinical.approve'
WHERE r.code = 'DOCTOR'
ON CONFLICT DO NOTHING;
