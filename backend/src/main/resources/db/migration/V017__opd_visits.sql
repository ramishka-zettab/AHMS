-- OPD schema (AHMS-84): doctors, their sessions and leave, appointments, visits and queue tokens. Every attended
-- encounter, booked or walk-in, is one visit, and each visit is paying or non-paying (Q10, standard default).
-- This script only creates opd objects. It never changes another schema's rows.
--
-- gender_code and cancel_reason_code hold item codes of core.ref_list ('gender', 'appointment_cancel_reason') and have
-- no foreign key, because the item key is (list_id, code).

CREATE TABLE opd.doctor_profile (
    id                  bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id             bigint      NOT NULL REFERENCES core.app_user (id),
    registration_number varchar(50) NOT NULL,
    title               varchar(100),
    room                varchar(50),
    gender_code         varchar(49),
    active              boolean     NOT NULL DEFAULT true,
    created_at          timestamptz NOT NULL DEFAULT now(),
    lock_version        bigint      NOT NULL DEFAULT 0,
    CONSTRAINT doctor_profile_user_id_key UNIQUE (user_id),
    CONSTRAINT doctor_profile_registration_number CHECK (btrim(registration_number) <> '')
);

-- A weekly session. weekday is ISO: 1 = Monday, 7 = Sunday. Times are the hospital's local time.
CREATE TABLE opd.schedule (
    id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    doctor_id    bigint   NOT NULL REFERENCES opd.doctor_profile (id),
    weekday      smallint NOT NULL,
    start_time   time     NOT NULL,
    end_time     time     NOT NULL,
    active       boolean  NOT NULL DEFAULT true,
    lock_version bigint   NOT NULL DEFAULT 0,
    CONSTRAINT schedule_start_key UNIQUE (doctor_id, weekday, start_time),
    CONSTRAINT schedule_weekday CHECK (weekday BETWEEN 1 AND 7),
    CONSTRAINT schedule_times CHECK (end_time > start_time)
);

CREATE TABLE opd.leave (
    id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    doctor_id    bigint       NOT NULL REFERENCES opd.doctor_profile (id),
    from_date    date         NOT NULL,
    to_date      date         NOT NULL,
    reason       varchar(500) NOT NULL,
    created_at   timestamptz  NOT NULL DEFAULT now(),
    lock_version bigint       NOT NULL DEFAULT 0,
    CONSTRAINT leave_dates CHECK (to_date >= from_date),
    CONSTRAINT leave_reason CHECK (btrim(reason) <> '')
);

CREATE INDEX leave_doctor_id_idx ON opd.leave (doctor_id);

CREATE TABLE opd.appointment (
    id                 bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    patient_id         bigint       NOT NULL REFERENCES patient.patient (id),
    doctor_id          bigint       NOT NULL REFERENCES opd.doctor_profile (id),
    starts_at          timestamptz  NOT NULL,
    reason             varchar(500),
    status             varchar(20)  NOT NULL DEFAULT 'BOOKED',
    cancel_reason_code varchar(49),
    created_by         varchar(100) NOT NULL,
    created_at         timestamptz  NOT NULL DEFAULT now(),
    lock_version       bigint       NOT NULL DEFAULT 0,
    CONSTRAINT appointment_status CHECK (status IN ('BOOKED', 'ARRIVED', 'COMPLETED', 'CANCELLED', 'NO_SHOW')),
    CONSTRAINT appointment_cancel_reason CHECK ((status = 'CANCELLED') = (cancel_reason_code IS NOT NULL))
);

CREATE INDEX appointment_patient_id_idx ON opd.appointment (patient_id);
CREATE INDEX appointment_doctor_day_idx ON opd.appointment (doctor_id, starts_at);

CREATE TABLE opd.visit (
    id                  bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    visit_no            varchar(60)   NOT NULL,
    patient_id          bigint        NOT NULL REFERENCES patient.patient (id),
    doctor_id           bigint        NOT NULL REFERENCES opd.doctor_profile (id),
    appointment_id      bigint        REFERENCES opd.appointment (id),
    visit_date          date          NOT NULL,   -- the hospital's calendar day (Asia/Colombo)
    visit_type          varchar(20)   NOT NULL,
    type_change_reason  varchar(500),
    status              varchar(20)   NOT NULL DEFAULT 'OPEN',
    source              varchar(20)   NOT NULL,
    consultation_amount numeric(14,2),            -- set on completion; 0 when nothing is charged
    completed_at        timestamptz,
    created_by          varchar(100)  NOT NULL,
    created_at          timestamptz   NOT NULL DEFAULT now(),
    lock_version        bigint        NOT NULL DEFAULT 0,
    CONSTRAINT visit_visit_no_key UNIQUE (visit_no),
    CONSTRAINT visit_appointment_id_key UNIQUE (appointment_id),
    CONSTRAINT visit_visit_type CHECK (visit_type IN ('PAYING', 'NON_PAYING')),
    CONSTRAINT visit_status CHECK (status IN ('OPEN', 'IN_CONSULTATION', 'COMPLETED', 'BILLED')),
    CONSTRAINT visit_source CHECK (source IN ('APPOINTMENT', 'WALK_IN')),
    CONSTRAINT visit_source_appointment CHECK ((source = 'APPOINTMENT') = (appointment_id IS NOT NULL)),
    CONSTRAINT visit_completion CHECK ((status IN ('COMPLETED', 'BILLED')) = (completed_at IS NOT NULL)
        AND (status IN ('COMPLETED', 'BILLED')) = (consultation_amount IS NOT NULL)),
    CONSTRAINT visit_consultation_amount CHECK (consultation_amount >= 0)
);

-- One open visit per patient per day.
CREATE UNIQUE INDEX visit_one_open_per_day ON opd.visit (patient_id, visit_date)
    WHERE status IN ('OPEN', 'IN_CONSULTATION');
CREATE INDEX visit_patient_id_idx ON opd.visit (patient_id, visit_date);
CREATE INDEX visit_doctor_id_idx ON opd.visit (doctor_id, visit_date);

-- Issuing and calling tokens is AHMS-89.
CREATE TABLE opd.queue_token (
    id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    visit_id   bigint      NOT NULL REFERENCES opd.visit (id),
    token_no   varchar(60) NOT NULL,
    token_date date        NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT queue_token_visit_id_key UNIQUE (visit_id),
    CONSTRAINT queue_token_number_key UNIQUE (token_date, token_no)
);

-- A visit is never deleted, keeps its identity, and once finished changes only from COMPLETED to BILLED.
CREATE FUNCTION opd.visit_protect() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP <> 'UPDATE' THEN
        RAISE EXCEPTION 'visit rows cannot be deleted' USING ERRCODE = 'restrict_violation';
    END IF;
    IF (NEW.id, NEW.visit_no, NEW.patient_id, NEW.visit_date, NEW.source, NEW.appointment_id, NEW.created_by,
            NEW.created_at)
        IS DISTINCT FROM (OLD.id, OLD.visit_no, OLD.patient_id, OLD.visit_date, OLD.source, OLD.appointment_id,
            OLD.created_by, OLD.created_at) THEN
        RAISE EXCEPTION 'visit number, patient, date and source cannot change' USING ERRCODE = 'restrict_violation';
    END IF;
    IF OLD.status IN ('COMPLETED', 'BILLED') AND NOT (OLD.status = 'COMPLETED' AND NEW.status = 'BILLED'
        AND (to_jsonb(NEW) - 'status' - 'lock_version') = (to_jsonb(OLD) - 'status' - 'lock_version')) THEN
        RAISE EXCEPTION 'visit is finished: only COMPLETED to BILLED is allowed' USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER visit_protect BEFORE UPDATE OR DELETE ON opd.visit
    FOR EACH ROW EXECUTE FUNCTION opd.visit_protect();
CREATE TRIGGER visit_protect_truncate BEFORE TRUNCATE ON opd.visit
    FOR EACH STATEMENT EXECUTE FUNCTION opd.visit_protect();
