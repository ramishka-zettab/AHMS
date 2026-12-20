-- Temporary number map (AHMS-25): the permanent number the server gave to a number a computer made up while offline
-- (TMP-REC1-0001 becomes PID000123). A later change from the same computer that names the temporary number is
-- rewritten to the permanent one before its module sees it. V011 is the highest number on dev; renumber on a clash
-- when rebasing.
-- Holds identifiers only (device, document type, numbers, user ids), never patient data, because the audit rows that
-- point at it can never be changed.

CREATE TABLE sync.temp_number_map (
    id               bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    device_id        varchar(100) NOT NULL,   -- the short name of the computer that made the temporary number
    doc_type         varchar(50)  NOT NULL,   -- the number sequence it belongs to, e.g. PATIENT
    temp_number      varchar(60)  NOT NULL,
    permanent_number varchar(60)  NOT NULL,
    mapped_by        varchar(100) NOT NULL,   -- the user whose upload made the mapping
    mapped_at        timestamptz  NOT NULL DEFAULT now(),
    reissued_at      timestamptz,             -- set when the printed documents were reissued with the permanent number
    reissued_by      varchar(100),
    CONSTRAINT temp_number_map_device_temp_key UNIQUE (device_id, temp_number),
    CONSTRAINT temp_number_map_temp_not_blank CHECK (btrim(temp_number) <> ''),
    CONSTRAINT temp_number_map_permanent_not_blank CHECK (btrim(permanent_number) <> ''),
    CONSTRAINT temp_number_map_numbers_differ CHECK (temp_number <> permanent_number),
    CONSTRAINT temp_number_map_reissue_complete CHECK ((reissued_at IS NULL) = (reissued_by IS NULL))
);

CREATE INDEX temp_number_map_permanent_idx ON sync.temp_number_map (permanent_number);
