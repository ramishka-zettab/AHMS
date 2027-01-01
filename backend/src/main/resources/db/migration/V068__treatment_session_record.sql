-- Recording a therapy session (AHMS-69): the checks and the blood pressure before it, who started and ended it, and
-- whether a therapy uses heat. What must be checked and the blood pressure window are settings, so the service checks
-- them; this script holds no clinical value.

-- Existing therapies count as without heat until an admin marks them.
ALTER TABLE treatment.therapy ADD COLUMN uses_heat boolean NOT NULL DEFAULT false;

CREATE TABLE treatment.session_record (
    session_id   bigint PRIMARY KEY REFERENCES treatment.therapy_session (id),
    -- Empty for a session skipped before it started.
    bp_systolic  integer,
    bp_diastolic integer,
    started_at   timestamptz,
    started_by   varchar(100),
    -- The rule an offline start did not meet when it reached the server.
    rule_missed  varchar(30),
    ended_at     timestamptz,
    ended_by     varchar(100),
    -- When the server got each part, which is later for an offline record.
    created_at   timestamptz NOT NULL DEFAULT now(),
    closed_at    timestamptz,
    CONSTRAINT session_record_start_complete CHECK (
        num_nulls(bp_systolic, bp_diastolic, started_at, started_by) IN (0, 4)),
    CONSTRAINT session_record_end_complete CHECK (num_nulls(ended_at, ended_by, closed_at) IN (0, 3)),
    CONSTRAINT session_record_not_empty CHECK (started_at IS NOT NULL OR ended_at IS NOT NULL),
    -- Guards against typing errors only, not a clinical limit.
    CONSTRAINT session_record_bp CHECK (bp_diastolic >= 1 AND bp_diastolic < bp_systolic AND bp_systolic <= 300),
    CONSTRAINT session_record_rule_missed CHECK (
        rule_missed IN ('PRE_CHECK_MISSING', 'BP_WINDOW_NOT_SET', 'BP_OUTSIDE_WINDOW'))
);

CREATE TABLE treatment.session_pre_check (
    session_id bigint      NOT NULL REFERENCES treatment.session_record (session_id),
    check_code varchar(49) NOT NULL,   -- reference list session_pre_check
    PRIMARY KEY (session_id, check_code)
);

CREATE FUNCTION treatment.session_record_protect() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.ended_at IS NOT NULL
            OR (NEW.session_id, NEW.bp_systolic, NEW.bp_diastolic, NEW.started_at, NEW.started_by, NEW.rule_missed,
                NEW.created_at)
            IS DISTINCT FROM
               (OLD.session_id, OLD.bp_systolic, OLD.bp_diastolic, OLD.started_at, OLD.started_by, OLD.rule_missed,
                OLD.created_at) THEN
        RAISE EXCEPTION 'a session record is ended once and never changed' USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER session_record_protect BEFORE UPDATE ON treatment.session_record
    FOR EACH ROW EXECUTE FUNCTION treatment.session_record_protect();

CREATE FUNCTION treatment.session_pre_check_protect() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'a pre-check is never changed' USING ERRCODE = 'restrict_violation';
END;
$$;
CREATE TRIGGER session_pre_check_protect BEFORE UPDATE ON treatment.session_pre_check
    FOR EACH ROW EXECUTE FUNCTION treatment.session_pre_check_protect();

CREATE TRIGGER session_record_no_delete BEFORE DELETE ON treatment.session_record
    FOR EACH ROW EXECUTE FUNCTION treatment.refuse_delete();
CREATE TRIGGER session_pre_check_no_delete BEFORE DELETE ON treatment.session_pre_check
    FOR EACH ROW EXECUTE FUNCTION treatment.refuse_delete();
