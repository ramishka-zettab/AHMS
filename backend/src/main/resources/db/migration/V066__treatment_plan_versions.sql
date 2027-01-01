-- Treatment plans are versioned on change (AHMS-61): each change adds a version with its start date, package and lines,
-- and no version is ever changed or deleted. Also the key treatment.plan.manage for roles that already exist.
-- Fails on a database that already holds plans. None can exist: nothing entered plans before this script.

CREATE TABLE treatment.treatment_plan_version (
    plan_id        bigint       NOT NULL REFERENCES treatment.treatment_plan (id),
    version        integer      NOT NULL,        -- the highest one is in force
    start_date     date         NOT NULL,        -- day 1 of the lines
    entitlement_id bigint       REFERENCES treatment.package_entitlement (id),   -- null: every day is charged separately
    created_by     varchar(100) NOT NULL,
    created_at     timestamptz  NOT NULL DEFAULT now(),
    PRIMARY KEY (plan_id, version),
    CONSTRAINT treatment_plan_version_number CHECK (version >= 1)
);
CREATE INDEX treatment_plan_version_entitlement_id_idx ON treatment.treatment_plan_version (entitlement_id);

ALTER TABLE treatment.treatment_plan
    DROP COLUMN start_date,
    DROP COLUMN lock_version,
    ADD COLUMN request_key varchar(100) NOT NULL,   -- the same on every retry of one new plan
    ADD CONSTRAINT treatment_plan_request_key_key UNIQUE (request_key);

DROP INDEX treatment.treatment_plan_line_plan_id_idx;
ALTER TABLE treatment.treatment_plan_line
    ADD COLUMN version integer NOT NULL,
    ADD CONSTRAINT treatment_plan_line_version_fkey FOREIGN KEY (plan_id, version)
        REFERENCES treatment.treatment_plan_version (plan_id, version);
CREATE INDEX treatment_plan_line_version_idx ON treatment.treatment_plan_line (plan_id, version);

CREATE FUNCTION treatment.plan_version_check() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.entitlement_id IS NOT NULL AND NOT EXISTS (
            SELECT 1 FROM treatment.package_entitlement e JOIN treatment.treatment_plan p
                ON p.patient_id = e.patient_id WHERE e.id = NEW.entitlement_id AND p.id = NEW.plan_id) THEN
        RAISE EXCEPTION 'the package of the plan belongs to another patient' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER treatment_plan_version_check BEFORE INSERT ON treatment.treatment_plan_version
    FOR EACH ROW EXECUTE FUNCTION treatment.plan_version_check();

CREATE FUNCTION treatment.plan_history_protect() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'a version of a plan is never changed or deleted' USING ERRCODE = 'restrict_violation';
END;
$$;
CREATE TRIGGER treatment_plan_version_protect BEFORE UPDATE OR DELETE ON treatment.treatment_plan_version
    FOR EACH ROW EXECUTE FUNCTION treatment.plan_history_protect();
CREATE TRIGGER treatment_plan_line_protect BEFORE UPDATE OR DELETE ON treatment.treatment_plan_line
    FOR EACH ROW EXECUTE FUNCTION treatment.plan_history_protect();

CREATE TRIGGER treatment_plan_version_no_truncate BEFORE TRUNCATE ON treatment.treatment_plan_version
    FOR EACH STATEMENT EXECUTE FUNCTION treatment.plan_history_protect();
CREATE TRIGGER treatment_plan_line_no_truncate BEFORE TRUNCATE ON treatment.treatment_plan_line
    FOR EACH STATEMENT EXECUTE FUNCTION treatment.plan_history_protect();

-- A later line would change a version that is in the history: lines come in the transaction that adds their version.
CREATE FUNCTION treatment.plan_line_check() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF EXISTS (SELECT 1 FROM treatment.treatment_plan_version
            WHERE plan_id = NEW.plan_id AND version = NEW.version AND created_at <> now()) THEN
        RAISE EXCEPTION 'a line is added only together with its version' USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER treatment_plan_line_check BEFORE INSERT ON treatment.treatment_plan_line
    FOR EACH ROW EXECUTE FUNCTION treatment.plan_line_check();

CREATE FUNCTION treatment.plan_check() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'UPDATE' THEN
        IF (NEW.patient_id, NEW.admission_id) IS DISTINCT FROM (OLD.patient_id, OLD.admission_id) THEN
            RAISE EXCEPTION 'a plan keeps its patient and admission' USING ERRCODE = 'restrict_violation';
        END IF;
    END IF;
    IF NEW.admission_id IS NOT NULL AND NOT EXISTS (
            SELECT 1 FROM ipd.admission WHERE id = NEW.admission_id AND patient_id = NEW.patient_id) THEN
        RAISE EXCEPTION 'the admission of the plan belongs to another patient' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER treatment_plan_check BEFORE INSERT OR UPDATE ON treatment.treatment_plan
    FOR EACH ROW EXECUTE FUNCTION treatment.plan_check();

-- R__core_role_defaults.sql grants only to roles it creates; on an empty database the seeds do it.
INSERT INTO core.permission (key, description, area)
VALUES ('treatment.plan.manage', 'Enter treatment plans and book therapy sessions', 'clinical')
ON CONFLICT (key) DO NOTHING;

INSERT INTO core.role_permission (role_id, permission_id, limited)
SELECT r.id, p.id, false
FROM core.role r CROSS JOIN core.permission p
WHERE r.code IN ('DOCTOR', 'THERAPIST') AND p.key = 'treatment.plan.manage'
ON CONFLICT DO NOTHING;
