-- Duplicate detection (AHMS-56): the scoring rules an admin can change, and the review queue of possible duplicates.
-- A flag only points at two patient records. It never changes, merges or deletes either of them (a full merge is a
-- later release, AHMS-78). V011 is the number sequence, so this script is V012.
--
-- duplicate_rule holds the weights, the flag threshold and how close two names must be to count as "similar". The
-- defaults are seeded by R__patient_duplicate_rule.sql; the screen to change them belongs to the settings module
-- (AHMS-144).

CREATE TABLE patient.duplicate_rule (
    rule_key   varchar(40)  PRIMARY KEY,
    value      integer      NOT NULL,
    updated_at timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT duplicate_rule_value_not_negative CHECK (value >= 0)
);

-- One flag per unordered pair of patients. decided_by is the user id as text, the same form the audit log uses.
CREATE TABLE patient.duplicate_flag (
    id                   bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    patient_id           bigint       NOT NULL REFERENCES patient.patient (id),
    candidate_patient_id bigint       NOT NULL REFERENCES patient.patient (id),
    score                integer      NOT NULL,
    reasons              text[]       NOT NULL,
    status               varchar(20)  NOT NULL DEFAULT 'OPEN',
    decision_reason      varchar(500),
    primary_patient_id   bigint       REFERENCES patient.patient (id),
    decided_by           varchar(64),
    decided_at           timestamptz,
    created_at           timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT duplicate_flag_status CHECK (status IN ('OPEN', 'NOT_DUPLICATE', 'CONFIRMED')),
    CONSTRAINT duplicate_flag_two_patients CHECK (patient_id <> candidate_patient_id),
    CONSTRAINT duplicate_flag_score CHECK (score >= 0),
    CONSTRAINT duplicate_flag_open_has_no_decision CHECK (status <> 'OPEN' OR (decision_reason IS NULL
        AND primary_patient_id IS NULL AND decided_by IS NULL AND decided_at IS NULL)),
    CONSTRAINT duplicate_flag_decided_has_who CHECK (status = 'OPEN' OR (decided_by IS NOT NULL
        AND decided_at IS NOT NULL)),
    CONSTRAINT duplicate_flag_not_duplicate_has_reason CHECK (status <> 'NOT_DUPLICATE'
        OR (decision_reason IS NOT NULL AND btrim(decision_reason) <> '' AND primary_patient_id IS NULL)),
    CONSTRAINT duplicate_flag_confirmed_has_primary CHECK (status <> 'CONFIRMED'
        OR (primary_patient_id IS NOT NULL AND primary_patient_id IN (patient_id, candidate_patient_id)))
);

-- The same two patients never get a second flag, whichever of them was checked first.
CREATE UNIQUE INDEX duplicate_flag_pair_key ON patient.duplicate_flag
    (least(patient_id, candidate_patient_id), greatest(patient_id, candidate_patient_id));
CREATE INDEX duplicate_flag_status_idx ON patient.duplicate_flag (status, id);
CREATE INDEX duplicate_flag_candidate_idx ON patient.duplicate_flag (candidate_patient_id);
CREATE INDEX duplicate_flag_primary_idx ON patient.duplicate_flag (primary_patient_id)
    WHERE primary_patient_id IS NOT NULL;

-- The candidate search (DuplicateCheckService) looks other patients up by these columns.
CREATE INDEX patient_date_of_birth_idx ON patient.patient (date_of_birth);
CREATE INDEX patient_first_name_lower_idx ON patient.patient (lower(btrim(first_name)));
CREATE INDEX patient_last_name_lower_idx ON patient.patient (lower(btrim(last_name)));
CREATE INDEX patient_contact_mobile_idx ON patient.patient_contact (mobile) WHERE mobile IS NOT NULL;

-- Flags are never deleted: a wrong flag is answered "not a duplicate", and the answer can be undone.
CREATE TRIGGER duplicate_flag_no_delete BEFORE DELETE ON patient.duplicate_flag
    FOR EACH ROW EXECUTE FUNCTION patient.forbid_delete();
CREATE TRIGGER duplicate_flag_no_truncate BEFORE TRUNCATE ON patient.duplicate_flag
    FOR EACH STATEMENT EXECUTE FUNCTION patient.forbid_delete();

REVOKE DELETE, TRUNCATE ON patient.duplicate_flag FROM PUBLIC, CURRENT_USER;
