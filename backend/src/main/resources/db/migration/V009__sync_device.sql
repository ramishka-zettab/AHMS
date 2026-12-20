-- Device registry (AHMS-155): each computer that can work offline is registered with a short name (REC1, PH1).
-- Offline numbers and the ward-main-computer rule depend on this identity ([PLAN] Q4, Q30).
-- The device credential is shown once at registration; only its SHA-256 is stored (the credential is 256 random
-- bits, so an unsalted fast hash is safe and lets the sync API look a device up by credential).
-- Rows are never deleted: a revoked device keeps its name so old offline records stay unambiguous.

CREATE TABLE sync.device (
    id              bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    short_name      varchar(20)  NOT NULL UNIQUE,
    -- Free text until reference data (departments and wards) exists; then it can become a foreign key.
    department      varchar(50)  NOT NULL,
    is_ward_main    boolean      NOT NULL DEFAULT false,
    status          varchar(10)  NOT NULL DEFAULT 'ACTIVE',
    credential_hash char(64)     NOT NULL UNIQUE,
    registered_by   varchar(100) NOT NULL,
    registered_at   timestamptz  NOT NULL DEFAULT now(),
    revoked_by      varchar(100),
    revoked_at      timestamptz,
    last_upload_at  timestamptz,
    CONSTRAINT device_short_name_format CHECK (short_name ~ '^[A-Z][A-Z0-9]{0,19}$'),
    CONSTRAINT device_department_not_blank CHECK (btrim(department) <> ''),
    CONSTRAINT device_status CHECK (status IN ('ACTIVE', 'REVOKED')),
    CONSTRAINT device_credential_hash_format CHECK (credential_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT device_revoked_consistent CHECK ((status = 'REVOKED') = (revoked_at IS NOT NULL))
);

-- At most one active ward main computer per department, whatever the case or outer spaces (the single-writer rule for offline bed allocation, Q30).
CREATE UNIQUE INDEX device_one_active_ward_main ON sync.device (lower(btrim(department))) WHERE is_ward_main AND status = 'ACTIVE';
