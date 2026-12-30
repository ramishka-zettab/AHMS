-- AHMS-273: offline changes the server holds, sealed, until an administrator decides or the author uploads them.
-- Never holds a readable payload: sealed_copy can only be opened with the server's recovery key. Rows are never
-- deleted; an open row can only be settled, which clears the copy unless it was refused.
-- A row is unverified (anyone on the computer can seal one in another's name), so several may share a key or a number:
-- none may keep the genuine one out. Only the same copy is stored once.

-- The temporary number of a refused registration: it never gets a permanent one, so the author's later changes that use
-- it are not to wait for a held row claiming the same number.
ALTER TABLE sync.idempotency ADD COLUMN temp_number varchar(60);

CREATE TABLE sync.held_change (
    id              bigint       GENERATED ALWAYS AS IDENTITY CONSTRAINT held_change_pkey PRIMARY KEY,
    device_id       varchar(100) NOT NULL,
    idempotency_key varchar(100) NOT NULL,
    seq             bigint       NOT NULL CONSTRAINT held_change_seq_positive CHECK (seq >= 1),
    author_id       varchar(100) NOT NULL,
    sender_id       varchar(100) NOT NULL,
    change_type     varchar(100) NOT NULL,
    temp_number     varchar(60),             -- what later changes call the record this one creates
    event_at        timestamptz,             -- NULL when outside the accepted window, as for INVALID_TIME
    entered_at      timestamptz,
    received_at     timestamptz  NOT NULL,
    sealed_copy     jsonb,
    copy_hash       char(64)     NOT NULL
        CONSTRAINT held_change_copy_hash_format CHECK (copy_hash ~ '^[0-9a-f]{64}$'),
    status          varchar(10)  NOT NULL DEFAULT 'OPEN',
    settled_by      varchar(100),
    settled_at      timestamptz,
    result_code     varchar(100),
    entity_id       varchar(100),
    CONSTRAINT held_change_copy_once UNIQUE (device_id, idempotency_key, copy_hash),
    CONSTRAINT held_change_status CHECK (status IN ('OPEN', 'APPROVED', 'REFUSED', 'BY_AUTHOR')),
    CONSTRAINT held_change_settled_complete CHECK (
        (status = 'OPEN') = (settled_by IS NULL) AND (status = 'OPEN') = (settled_at IS NULL)),
    CONSTRAINT held_change_copy_kept_until_applied CHECK ((status IN ('OPEN', 'REFUSED')) = (sealed_copy IS NOT NULL))
);

CREATE FUNCTION sync.protect_held_change() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP <> 'UPDATE' THEN
        RAISE EXCEPTION 'sync.held_change rows are never deleted';
    END IF;
    IF OLD.status <> 'OPEN' THEN
        RAISE EXCEPTION 'only an open held change can be settled';
    END IF;
    IF ROW(NEW.id, NEW.copy_hash, NEW.device_id, NEW.idempotency_key, NEW.seq, NEW.author_id, NEW.sender_id, NEW.change_type,
               NEW.temp_number, NEW.event_at, NEW.entered_at, NEW.received_at)
           IS DISTINCT FROM
           ROW(OLD.id, OLD.copy_hash, OLD.device_id, OLD.idempotency_key, OLD.seq, OLD.author_id, OLD.sender_id, OLD.change_type,
               OLD.temp_number, OLD.event_at, OLD.entered_at, OLD.received_at)
        OR (NEW.sealed_copy IS NOT NULL AND NEW.sealed_copy IS DISTINCT FROM OLD.sealed_copy) THEN
        RAISE EXCEPTION 'what a held change received cannot be rewritten';
    END IF;
    IF NEW.status = 'OPEN' THEN
        RAISE EXCEPTION 'only an open held change can be settled, not edited';
    END IF;
    RETURN NEW;
END;
$$;

CREATE INDEX held_change_device_seq_idx ON sync.held_change (device_id, seq);

CREATE TRIGGER held_change_protect BEFORE UPDATE OR DELETE ON sync.held_change
    FOR EACH ROW EXECUTE FUNCTION sync.protect_held_change();
CREATE TRIGGER held_change_no_truncate BEFORE TRUNCATE ON sync.held_change
    FOR EACH STATEMENT EXECUTE FUNCTION sync.protect_held_change();

REVOKE DELETE, TRUNCATE ON sync.held_change FROM PUBLIC, CURRENT_USER;
