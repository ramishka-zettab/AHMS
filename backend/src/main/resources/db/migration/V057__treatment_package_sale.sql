-- Selling and cancelling a package (AHMS-53): where it was sold, its charge, the request that sold it, and who
-- cancelled it and why. A package is used only within its days and never after it was cancelled, and the sessions of one
-- day use one package session together ("one package session = one therapy day", AHMS-61); the functions of V056 are
-- replaced to say so. Also the keys package.sell and package.cancel for roles that already exist.
-- Fails on a database that already holds entitlements, because they say neither where nor by which request they were
-- sold. None can exist: nothing sold packages before this script.

ALTER TABLE treatment.package_entitlement
    ADD COLUMN visit_id      bigint REFERENCES opd.visit (id),
    ADD COLUMN charge_id     bigint REFERENCES billing.charge (id),   -- null when a non-paying patient is not charged
    ADD COLUMN request_key   varchar(100) NOT NULL,                   -- the same on every retry of one sale
    ADD COLUMN cancelled_at  timestamptz,
    ADD COLUMN cancelled_by  varchar(100),
    ADD COLUMN cancel_reason varchar(500),
    ADD CONSTRAINT package_entitlement_request_key_key UNIQUE (request_key),
    ADD CONSTRAINT package_entitlement_charge_id_key UNIQUE (charge_id),
    ADD CONSTRAINT package_entitlement_sold_at CHECK (num_nonnulls(visit_id, admission_id) = 1),
    ADD CONSTRAINT package_entitlement_cancelled CHECK (
        num_nonnulls(cancelled_at, cancelled_by, cancel_reason) IN (0, 3) AND btrim(cancel_reason) <> '');
CREATE INDEX package_entitlement_visit_id_idx ON treatment.package_entitlement (visit_id);

-- The hospital's calendar day of a session.
CREATE FUNCTION treatment.session_day(starts_at timestamptz) RETURNS date LANGUAGE sql STABLE AS $$
    SELECT (starts_at AT TIME ZONE 'Asia/Colombo')::date
$$;

CREATE OR REPLACE FUNCTION treatment.entitlement_usage_check() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    entitlement treatment.package_entitlement%ROWTYPE;
    session     treatment.therapy_session%ROWTYPE;
BEGIN
    -- Locked, so two sessions ending together cannot both take the last one.
    SELECT * INTO entitlement FROM treatment.package_entitlement WHERE id = NEW.entitlement_id FOR UPDATE;
    -- Shared lock: the session cannot be cancelled between this check and the commit.
    SELECT * INTO session FROM treatment.therapy_session WHERE id = NEW.session_id FOR SHARE;
    IF entitlement.cancelled_at IS NOT NULL THEN
        RAISE EXCEPTION 'the package was cancelled' USING ERRCODE = 'check_violation';
    END IF;
    IF session.patient_id <> entitlement.patient_id THEN
        RAISE EXCEPTION 'the package belongs to another patient' USING ERRCODE = 'check_violation';
    END IF;
    IF session.status NOT IN ('DONE', 'PARTIAL') THEN
        RAISE EXCEPTION 'only a completed or partial session uses a package' USING ERRCODE = 'check_violation';
    END IF;
    IF treatment.session_day(session.starts_at) NOT BETWEEN entitlement.valid_from AND entitlement.valid_to THEN
        RAISE EXCEPTION 'the session is outside the days of the package' USING ERRCODE = 'check_violation';
    END IF;
    -- The days already used, without this one: a second session of the same day takes nothing more.
    IF (SELECT count(DISTINCT treatment.session_day(s.starts_at))
            FROM treatment.entitlement_usage u JOIN treatment.therapy_session s ON s.id = u.session_id
            WHERE u.entitlement_id = NEW.entitlement_id
                AND treatment.session_day(s.starts_at) <> treatment.session_day(session.starts_at))
            >= entitlement.sessions_total THEN
        RAISE EXCEPTION 'the package has no sessions left' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE OR REPLACE FUNCTION treatment.used_session_protect() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF (NEW.patient_id <> OLD.patient_id OR NEW.status NOT IN ('DONE', 'PARTIAL') OR NEW.starts_at <> OLD.starts_at)
            AND EXISTS (SELECT 1 FROM treatment.entitlement_usage WHERE session_id = OLD.id) THEN
        RAISE EXCEPTION 'a session that used a package stays completed or partial, for the same patient and time'
            USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE OR REPLACE FUNCTION treatment.used_entitlement_protect() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    used      bigint;
    first_day date;
    last_day  date;
BEGIN
    IF OLD.cancelled_at IS NOT NULL THEN
        RAISE EXCEPTION 'a cancelled package is never changed' USING ERRCODE = 'restrict_violation';
    END IF;
    SELECT count(DISTINCT treatment.session_day(s.starts_at)), min(treatment.session_day(s.starts_at)),
            max(treatment.session_day(s.starts_at))
        INTO used, first_day, last_day
        FROM treatment.entitlement_usage u JOIN treatment.therapy_session s ON s.id = u.session_id
        WHERE u.entitlement_id = OLD.id;
    IF used = 0 THEN
        RETURN NEW;
    END IF;
    IF NEW.cancelled_at IS NOT NULL THEN
        RAISE EXCEPTION 'a used package cannot be cancelled' USING ERRCODE = 'restrict_violation';
    END IF;
    IF used > NEW.sessions_total THEN
        RAISE EXCEPTION 'more sessions were already used' USING ERRCODE = 'restrict_violation';
    END IF;
    IF NEW.patient_id <> OLD.patient_id THEN
        RAISE EXCEPTION 'a used package keeps its patient' USING ERRCODE = 'restrict_violation';
    END IF;
    IF first_day < NEW.valid_from OR last_day > NEW.valid_to THEN
        RAISE EXCEPTION 'a used session would fall outside the days of the package'
            USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE FUNCTION treatment.entitlement_visit_check() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM opd.visit WHERE id = NEW.visit_id AND patient_id = NEW.patient_id)
            AND NOT EXISTS (SELECT 1 FROM ipd.admission WHERE id = NEW.admission_id AND patient_id = NEW.patient_id)
            AND num_nonnulls(NEW.visit_id, NEW.admission_id) = 1 THEN
        RAISE EXCEPTION 'the package is sold at a visit or admission of its own patient'
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER package_entitlement_visit_check
    BEFORE INSERT OR UPDATE OF patient_id, visit_id, admission_id ON treatment.package_entitlement
    FOR EACH ROW EXECUTE FUNCTION treatment.entitlement_visit_check();

-- R__core_role_defaults.sql grants only to roles it creates. On an empty database there is no role yet and the seeds do
-- it. Never changes another grant.
INSERT INTO core.permission (key, description, area)
VALUES ('package.sell', 'Sell a treatment package to a patient and see what is left of it', 'billing'),
       ('package.cancel', 'Cancel an unused treatment package and reverse its charge', 'billing')
ON CONFLICT (key) DO NOTHING;

INSERT INTO core.role_permission (role_id, permission_id, limited)
SELECT r.id, p.id, g.limited
FROM (VALUES
    ('RECEPTION', 'package.sell', false),
    ('CASHIER', 'package.sell', false),
    ('ADMIN', 'package.sell', true),
    ('ADMIN', 'package.cancel', false)
) AS g (role_code, permission_key, limited)
JOIN core.role r ON r.code = g.role_code
JOIN core.permission p ON p.key = g.permission_key
ON CONFLICT DO NOTHING;
