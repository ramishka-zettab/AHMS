-- Booking therapy sessions (AHMS-65): the room, the therapists, and no double booking of a room, a therapist or a
-- patient. A session keeps the minutes and the buffer it was booked with, so a later setting changes new bookings only.
-- The same-sex rule and the number of therapists depend on settings and the catalogue, so the service checks them.
-- Fails on a database that already holds sessions, because they have no room. None can exist: nothing booked before this.

-- Worked out in UTC, because only then PostgreSQL accepts it in a constraint.
CREATE FUNCTION treatment.session_period(starts_at timestamptz, minutes integer) RETURNS tstzrange
    LANGUAGE sql IMMUTABLE AS $$
    SELECT tstzrange(starts_at, ((starts_at AT TIME ZONE 'UTC') + make_interval(mins => minutes)) AT TIME ZONE 'UTC')
$$;

-- "=" on an id inside an exclusion constraint needs btree_gist, which V048 installed.
ALTER TABLE treatment.therapy_session
    ADD COLUMN room_id        bigint  NOT NULL REFERENCES treatment.therapy_room (id),
    ADD COLUMN buffer_minutes integer NOT NULL,
    -- How long the room and the therapists are taken; empty when the session does not happen.
    ADD COLUMN busy tstzrange NOT NULL GENERATED ALWAYS AS (
        CASE WHEN status IN ('SKIPPED', 'CANCELLED', 'NO_SHOW') THEN 'empty'::tstzrange
             ELSE treatment.session_period(starts_at, duration_minutes + buffer_minutes) END) STORED,
    ADD CONSTRAINT therapy_session_buffer_minutes CHECK (buffer_minutes >= 0),
    ADD CONSTRAINT therapy_session_busy_key UNIQUE (id, busy),   -- lets session_therapist copy it
    ADD CONSTRAINT therapy_session_room_no_overlap EXCLUDE USING gist (room_id WITH =, busy WITH &&),
    ADD CONSTRAINT therapy_session_patient_no_overlap EXCLUDE USING gist (
        patient_id WITH =, treatment.session_period(starts_at, duration_minutes) WITH &&)
        WHERE (status NOT IN ('SKIPPED', 'CANCELLED', 'NO_SHOW'));

CREATE TABLE treatment.session_therapist (
    session_id   bigint    NOT NULL,
    therapist_id bigint    NOT NULL REFERENCES treatment.therapist_profile (id),
    busy         tstzrange NOT NULL,   -- the session's, kept the same by the foreign key
    PRIMARY KEY (session_id, therapist_id),
    CONSTRAINT session_therapist_session_fkey FOREIGN KEY (session_id, busy)
        REFERENCES treatment.therapy_session (id, busy) ON UPDATE CASCADE,
    CONSTRAINT session_therapist_no_overlap EXCLUDE USING gist (therapist_id WITH =, busy WITH &&)
);

-- Named to run after therapy_session_used_protect, whose message is the more precise one.
CREATE FUNCTION treatment.session_state_check() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.status <> OLD.status AND NOT (
            (OLD.status = 'SCHEDULED' AND NEW.status IN ('IN_PROGRESS', 'SKIPPED', 'CANCELLED', 'NO_SHOW'))
            OR (OLD.status = 'IN_PROGRESS' AND NEW.status IN ('DONE', 'PARTIAL', 'SKIPPED'))) THEN
        RAISE EXCEPTION 'a session cannot go from % to %', OLD.status, NEW.status USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER therapy_session_valid_state BEFORE UPDATE ON treatment.therapy_session
    FOR EACH ROW EXECUTE FUNCTION treatment.session_state_check();

CREATE FUNCTION treatment.session_plan_check() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.plan_line_id IS NOT NULL AND NOT EXISTS (
            SELECT 1 FROM treatment.treatment_plan_line l JOIN treatment.treatment_plan p ON p.id = l.plan_id
            WHERE l.id = NEW.plan_line_id AND l.therapy_id = NEW.therapy_id AND p.patient_id = NEW.patient_id) THEN
        RAISE EXCEPTION 'the plan is for another patient or therapy' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER therapy_session_plan_check BEFORE INSERT OR UPDATE ON treatment.therapy_session
    FOR EACH ROW EXECUTE FUNCTION treatment.session_plan_check();
