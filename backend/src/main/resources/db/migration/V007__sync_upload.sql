-- Sync upload (AHMS-157): what the server has already taken from each device, so an upload can repeat or resume.
-- V007 is the next free number after V006 (core_reference_data) on dev; renumber on a clash when rebasing.
-- idempotency holds references and a payload hash only, never the payload: it can contain patient data.

CREATE TABLE sync.device_cursor (
    device_id  varchar(100) PRIMARY KEY,
    last_seq   bigint       NOT NULL CONSTRAINT device_cursor_last_seq_not_negative CHECK (last_seq >= 0),   -- every change up to this number is settled
    updated_at timestamptz  NOT NULL
);

CREATE TABLE sync.idempotency (
    device_id       varchar(100) NOT NULL,
    idempotency_key varchar(100) NOT NULL,
    seq             bigint       NOT NULL CONSTRAINT idempotency_seq_positive CHECK (seq >= 1),
    change_type     varchar(100) NOT NULL,
    payload_hash    char(64)     NOT NULL CONSTRAINT idempotency_payload_hash_format CHECK (payload_hash ~ '^[0-9a-f]{64}$'),
    status          varchar(20)  NOT NULL CONSTRAINT idempotency_status_valid CHECK (status IN ('APPLIED', 'REJECTED')),
    result_code     varchar(100),
    entity_id       varchar(100),
    event_at        timestamptz  NOT NULL,   -- when it happened on the device
    entered_at      timestamptz  NOT NULL,   -- when the user entered it on the device
    received_at     timestamptz  NOT NULL,   -- when the server settled it
    user_id         varchar(100) NOT NULL,
    PRIMARY KEY (device_id, idempotency_key),
    UNIQUE (device_id, seq)
);
