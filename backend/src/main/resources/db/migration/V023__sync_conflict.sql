-- Clashes found while uploading offline changes (AHMS-28). Both versions are kept until a person decides, rows are
-- never deleted, and a stock or money clash can only be closed by naming a correcting transaction.
--
-- device_values and server_values can hold personal data: the sync conflict API shows them only to someone who may
-- see the record, and audit rows never copy them.

CREATE TABLE sync.conflict (
    id               bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    device_id        varchar(100) NOT NULL,
    idempotency_key  varchar(100) NOT NULL,
    user_id          varchar(100) NOT NULL,
    change_type      varchar(100) NOT NULL,
    kind             varchar(10)  NOT NULL,
    entity           varchar(50)  NOT NULL,
    entity_id        varchar(100) NOT NULL,
    base_version     bigint,
    server_version   bigint,
    server_device_id varchar(100),
    device_values    jsonb        NOT NULL,
    server_values    jsonb        NOT NULL,
    event_at         timestamptz  NOT NULL,
    created_at       timestamptz  NOT NULL,
    status           varchar(10)  NOT NULL DEFAULT 'OPEN',
    resolution       varchar(15),
    device_fields    varchar(500),
    correction_ref   varchar(100),
    resolved_by      varchar(100),
    resolved_at      timestamptz,
    CONSTRAINT conflict_one_per_change UNIQUE (device_id, idempotency_key),
    CONSTRAINT conflict_kind CHECK (kind IN ('RECORD', 'STOCK', 'MONEY')),
    CONSTRAINT conflict_status CHECK (status IN ('OPEN', 'RESOLVED')),
    CONSTRAINT conflict_resolution CHECK (resolution IN ('KEEP_SERVER', 'KEEP_DEVICE', 'MERGE', 'CORRECTED')),
    CONSTRAINT conflict_resolved_complete CHECK (
        (status = 'OPEN') = (resolution IS NULL)
        AND (status = 'OPEN') = (resolved_by IS NULL)
        AND (status = 'OPEN') = (resolved_at IS NULL)),
    CONSTRAINT conflict_money_and_stock_need_a_correction CHECK (
        resolution IS NULL
        OR (kind = 'RECORD' AND resolution <> 'CORRECTED')
        OR (kind <> 'RECORD' AND resolution = 'CORRECTED' AND coalesce(btrim(correction_ref), '') <> ''))
);

CREATE INDEX conflict_status_idx ON sync.conflict (status, id);

CREATE FUNCTION sync.protect_conflict() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP <> 'UPDATE' THEN
        RAISE EXCEPTION 'sync.conflict rows are never deleted';
    END IF;
    IF OLD.status = 'RESOLVED'
        OR ROW(NEW.device_id, NEW.idempotency_key, NEW.user_id, NEW.change_type, NEW.kind, NEW.entity, NEW.entity_id,
               NEW.base_version, NEW.server_version, NEW.server_device_id, NEW.device_values, NEW.server_values,
               NEW.event_at, NEW.created_at)
           IS DISTINCT FROM
           ROW(OLD.device_id, OLD.idempotency_key, OLD.user_id, OLD.change_type, OLD.kind, OLD.entity, OLD.entity_id,
               OLD.base_version, OLD.server_version, OLD.server_device_id, OLD.device_values, OLD.server_values,
               OLD.event_at, OLD.created_at) THEN
        RAISE EXCEPTION 'a sync conflict keeps both versions; only an open one can be resolved';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER conflict_protect BEFORE UPDATE OR DELETE ON sync.conflict
    FOR EACH ROW EXECUTE FUNCTION sync.protect_conflict();
CREATE TRIGGER conflict_no_truncate BEFORE TRUNCATE ON sync.conflict
    FOR EACH STATEMENT EXECUTE FUNCTION sync.protect_conflict();

REVOKE DELETE, TRUNCATE ON sync.conflict FROM PUBLIC, CURRENT_USER;

-- The unbroken run of one computer's own offline edits of a record, so a later edit made on top of an earlier one is
-- not reported as a clash. From base_version to result_version nobody else wrote.
CREATE TABLE sync.device_edit (
    device_id      varchar(100) NOT NULL,
    entity         varchar(50)  NOT NULL,
    entity_id      varchar(100) NOT NULL,
    base_version   bigint       NOT NULL,
    result_version bigint       NOT NULL,
    PRIMARY KEY (device_id, entity, entity_id)
);
