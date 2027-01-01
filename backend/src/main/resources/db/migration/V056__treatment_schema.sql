-- Treatment tables (AHMS-48): the therapy catalogue, therapy rooms, therapists, packages and what is left of them,
-- treatment plans and therapy sessions. Seeds nothing: the hospital enters its own therapies and packages (Q26).
-- No amount is stored here; a therapy and a package point at an item of the price list (V052).
-- Not here, because another task decides them: cancelling and expiry of a package (AHMS-53), versions of a plan
-- (AHMS-61), who gives a session, in which room, and the clash rules (AHMS-65), pre-checks (AHMS-69).
-- room_type_code, oil and gender codes are items of core.ref_list; the service checks them, as elsewhere.

CREATE TABLE treatment.therapy (
    id                    bigint       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name_en               varchar(200) NOT NULL,
    name_si               varchar(200),
    name_ta               varchar(200),
    duration_minutes      integer      NOT NULL,
    room_type_code        varchar(49)  NOT NULL,
    staff_count           integer      NOT NULL,
    price_item_id         bigint       NOT NULL REFERENCES billing.price_item (id),
    default_oil_code      varchar(49),
    default_temperature_c numeric(4,1),
    active                boolean      NOT NULL DEFAULT true,
    created_at            timestamptz  NOT NULL DEFAULT now(),
    lock_version          bigint       NOT NULL DEFAULT 0,
    CONSTRAINT therapy_name_en_not_blank CHECK (btrim(name_en) <> ''),
    CONSTRAINT therapy_duration_minutes CHECK (duration_minutes BETWEEN 10 AND 180),
    CONSTRAINT therapy_staff_count CHECK (staff_count BETWEEN 1 AND 4),
    CONSTRAINT therapy_default_temperature CHECK (default_temperature_c > 0 AND default_temperature_c <= 100)
);
CREATE UNIQUE INDEX therapy_name_en_key ON treatment.therapy (lower(name_en));
CREATE INDEX therapy_price_item_id_idx ON treatment.therapy (price_item_id);

CREATE TABLE treatment.therapy_room (
    id             bigint       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name           varchar(100) NOT NULL,
    room_type_code varchar(49)  NOT NULL,
    active         boolean      NOT NULL DEFAULT true,
    created_at     timestamptz  NOT NULL DEFAULT now(),
    lock_version   bigint       NOT NULL DEFAULT 0,
    CONSTRAINT therapy_room_name_not_blank CHECK (btrim(name) <> '')
);
CREATE UNIQUE INDEX therapy_room_name_key ON treatment.therapy_room (lower(name));

-- The sex is required: the same-sex rule (AHMS-65) cannot work without it.
CREATE TABLE treatment.therapist_profile (
    id           bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id      bigint      NOT NULL REFERENCES core.app_user (id),
    gender_code  varchar(49) NOT NULL,
    active       boolean     NOT NULL DEFAULT true,
    created_at   timestamptz NOT NULL DEFAULT now(),
    lock_version bigint      NOT NULL DEFAULT 0,
    CONSTRAINT therapist_profile_user_id_key UNIQUE (user_id)
);

CREATE TABLE treatment.package_def (
    id            bigint       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name_en       varchar(200) NOT NULL,
    name_si       varchar(200),
    name_ta       varchar(200),
    days          integer      NOT NULL,
    sessions      integer      NOT NULL,
    price_item_id bigint       NOT NULL REFERENCES billing.price_item (id),
    active        boolean      NOT NULL DEFAULT true,
    created_at    timestamptz  NOT NULL DEFAULT now(),
    lock_version  bigint       NOT NULL DEFAULT 0,
    CONSTRAINT package_def_name_en_not_blank CHECK (btrim(name_en) <> ''),
    CONSTRAINT package_def_days CHECK (days > 0),
    CONSTRAINT package_def_sessions CHECK (sessions > 0)
);
CREATE UNIQUE INDEX package_def_name_en_key ON treatment.package_def (lower(name_en));
CREATE INDEX package_def_price_item_id_idx ON treatment.package_def (price_item_id);

-- A package sold to a patient. sessions_total is a copy, so a later change of the package does not change the sale.
CREATE TABLE treatment.package_entitlement (
    id             bigint       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    entitlement_no varchar(60)  NOT NULL,
    patient_id     bigint       NOT NULL REFERENCES patient.patient (id),
    package_id     bigint       NOT NULL REFERENCES treatment.package_def (id),
    admission_id   bigint       REFERENCES ipd.admission (id),   -- null for a course sold in OPD
    sessions_total integer      NOT NULL,
    valid_from     date         NOT NULL,
    valid_to       date         NOT NULL,
    created_by     varchar(100) NOT NULL,
    created_at     timestamptz  NOT NULL DEFAULT now(),
    lock_version   bigint       NOT NULL DEFAULT 0,
    CONSTRAINT package_entitlement_entitlement_no_key UNIQUE (entitlement_no),
    CONSTRAINT package_entitlement_sessions_total CHECK (sessions_total > 0),
    CONSTRAINT package_entitlement_period CHECK (valid_to >= valid_from)
);
CREATE INDEX package_entitlement_patient_id_idx ON treatment.package_entitlement (patient_id);
CREATE INDEX package_entitlement_package_id_idx ON treatment.package_entitlement (package_id);
CREATE INDEX package_entitlement_admission_id_idx ON treatment.package_entitlement (admission_id);

CREATE TABLE treatment.treatment_plan (
    id           bigint       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    patient_id   bigint       NOT NULL REFERENCES patient.patient (id),
    admission_id bigint       REFERENCES ipd.admission (id),
    start_date   date         NOT NULL,          -- day 1 of the lines
    created_by   varchar(100) NOT NULL,
    created_at   timestamptz  NOT NULL DEFAULT now(),
    lock_version bigint       NOT NULL DEFAULT 0
);
CREATE INDEX treatment_plan_patient_id_idx ON treatment.treatment_plan (patient_id);
CREATE INDEX treatment_plan_admission_id_idx ON treatment.treatment_plan (admission_id);

CREATE TABLE treatment.treatment_plan_line (
    id         bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    plan_id    bigint      NOT NULL REFERENCES treatment.treatment_plan (id),
    therapy_id bigint      NOT NULL REFERENCES treatment.therapy (id),
    from_day   integer     NOT NULL,
    to_day     integer     NOT NULL,
    frequency  varchar(20) NOT NULL,
    start_time time        NOT NULL,
    CONSTRAINT treatment_plan_line_days CHECK (from_day >= 1 AND to_day >= from_day),
    -- Fixed, not a reference list: code works out the therapy days from it.
    CONSTRAINT treatment_plan_line_frequency CHECK (frequency IN ('DAILY', 'ALTERNATE_DAYS', 'TWICE_A_WEEK'))
);
CREATE INDEX treatment_plan_line_plan_id_idx ON treatment.treatment_plan_line (plan_id);
CREATE INDEX treatment_plan_line_therapy_id_idx ON treatment.treatment_plan_line (therapy_id);

CREATE TABLE treatment.therapy_session (
    id               bigint       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    patient_id       bigint       NOT NULL REFERENCES patient.patient (id),
    therapy_id       bigint       NOT NULL REFERENCES treatment.therapy (id),
    plan_line_id     bigint       REFERENCES treatment.treatment_plan_line (id),   -- null for a single session
    starts_at        timestamptz  NOT NULL,
    duration_minutes integer      NOT NULL,      -- a copy: the therapy's may change later
    status           varchar(20)  NOT NULL DEFAULT 'SCHEDULED',
    reason_code      varchar(49),
    created_by       varchar(100) NOT NULL,
    created_at       timestamptz  NOT NULL DEFAULT now(),
    lock_version     bigint       NOT NULL DEFAULT 0,
    CONSTRAINT therapy_session_duration_minutes CHECK (duration_minutes > 0),
    CONSTRAINT therapy_session_status CHECK (status IN
        ('SCHEDULED', 'IN_PROGRESS', 'DONE', 'PARTIAL', 'SKIPPED', 'CANCELLED', 'NO_SHOW')),
    CONSTRAINT therapy_session_reason CHECK (
        (status IN ('PARTIAL', 'SKIPPED', 'CANCELLED', 'NO_SHOW')) = (reason_code IS NOT NULL))
);
CREATE INDEX therapy_session_patient_id_idx ON treatment.therapy_session (patient_id);
CREATE INDEX therapy_session_therapy_id_idx ON treatment.therapy_session (therapy_id);
CREATE INDEX therapy_session_plan_line_id_idx ON treatment.therapy_session (plan_line_id);
CREATE INDEX therapy_session_starts_at_idx ON treatment.therapy_session (starts_at);

-- One row per session taken from a package. Unique on the session alone, so it is stricter than one use per
-- (package, session): a session can never be taken from two packages either.
CREATE TABLE treatment.entitlement_usage (
    id             bigint       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    entitlement_id bigint       NOT NULL REFERENCES treatment.package_entitlement (id),
    session_id     bigint       NOT NULL REFERENCES treatment.therapy_session (id),
    created_by     varchar(100) NOT NULL,
    created_at     timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT entitlement_usage_session_id_key UNIQUE (session_id)
);
CREATE INDEX entitlement_usage_entitlement_id_idx ON treatment.entitlement_usage (entitlement_id);

CREATE FUNCTION treatment.entitlement_usage_check() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    entitlement treatment.package_entitlement%ROWTYPE;
    session     treatment.therapy_session%ROWTYPE;
BEGIN
    -- Locked, so two sessions ending together cannot both take the last one.
    SELECT * INTO entitlement FROM treatment.package_entitlement WHERE id = NEW.entitlement_id FOR UPDATE;
    -- Shared lock: the session cannot be cancelled between this check and the commit.
    SELECT * INTO session FROM treatment.therapy_session WHERE id = NEW.session_id FOR SHARE;
    IF session.patient_id <> entitlement.patient_id THEN
        RAISE EXCEPTION 'the package belongs to another patient' USING ERRCODE = 'check_violation';
    END IF;
    IF session.status NOT IN ('DONE', 'PARTIAL') THEN
        RAISE EXCEPTION 'only a completed or partial session uses a package' USING ERRCODE = 'check_violation';
    END IF;
    -- A session already taken from a package is left to the unique constraint, which names the real mistake.
    IF (SELECT count(*) FROM treatment.entitlement_usage u WHERE u.entitlement_id = NEW.entitlement_id
            AND u.session_id <> NEW.session_id) >= entitlement.sessions_total THEN
        RAISE EXCEPTION 'the package has no sessions left' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER entitlement_usage_check BEFORE INSERT ON treatment.entitlement_usage
    FOR EACH ROW EXECUTE FUNCTION treatment.entitlement_usage_check();

-- The same rules, kept by later changes of the session and of the package.
CREATE FUNCTION treatment.used_session_protect() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF (NEW.patient_id <> OLD.patient_id OR NEW.status NOT IN ('DONE', 'PARTIAL'))
            AND EXISTS (SELECT 1 FROM treatment.entitlement_usage WHERE session_id = OLD.id) THEN
        RAISE EXCEPTION 'a session that used a package stays completed or partial, for the same patient'
            USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER therapy_session_used_protect BEFORE UPDATE ON treatment.therapy_session
    FOR EACH ROW EXECUTE FUNCTION treatment.used_session_protect();

CREATE FUNCTION treatment.used_entitlement_protect() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    used bigint;
BEGIN
    SELECT count(*) INTO used FROM treatment.entitlement_usage WHERE entitlement_id = OLD.id;
    IF used > NEW.sessions_total THEN
        RAISE EXCEPTION 'more sessions were already used' USING ERRCODE = 'restrict_violation';
    END IF;
    IF used > 0 AND NEW.patient_id <> OLD.patient_id THEN
        RAISE EXCEPTION 'a used package keeps its patient' USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER package_entitlement_used_protect BEFORE UPDATE ON treatment.package_entitlement
    FOR EACH ROW EXECUTE FUNCTION treatment.used_entitlement_protect();

CREATE FUNCTION treatment.entitlement_usage_protect() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'a used session is never changed or deleted' USING ERRCODE = 'restrict_violation';
END;
$$;

CREATE TRIGGER entitlement_usage_protect BEFORE UPDATE OR DELETE ON treatment.entitlement_usage
    FOR EACH ROW EXECUTE FUNCTION treatment.entitlement_usage_protect();
CREATE TRIGGER entitlement_usage_protect_truncate BEFORE TRUNCATE ON treatment.entitlement_usage
    FOR EACH STATEMENT EXECUTE FUNCTION treatment.entitlement_usage_protect();

CREATE FUNCTION treatment.refuse_delete() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION '% rows are never deleted', TG_TABLE_NAME USING ERRCODE = 'restrict_violation';
END;
$$;

CREATE TRIGGER package_entitlement_no_delete BEFORE DELETE ON treatment.package_entitlement
    FOR EACH ROW EXECUTE FUNCTION treatment.refuse_delete();
CREATE TRIGGER treatment_plan_no_delete BEFORE DELETE ON treatment.treatment_plan
    FOR EACH ROW EXECUTE FUNCTION treatment.refuse_delete();
CREATE TRIGGER therapy_session_no_delete BEFORE DELETE ON treatment.therapy_session
    FOR EACH ROW EXECUTE FUNCTION treatment.refuse_delete();
