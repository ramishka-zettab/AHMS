-- Inpatient schema (AHMS-73): wards, rooms, beds, admissions, bed allocations, bed moves and leave. The database holds
-- the bed rule: a bed never has two active allocations, and is released only by a discharge or a recorded move.
-- This script creates ipd objects only and seeds nothing: wards, rooms and beds are hospital data.
--
-- sex_code holds an item code of core.ref_list 'gender' (no foreign key, the item key is (list_id, code)).
-- package_id and advance_payment_id have no foreign keys yet: their tables arrive with those modules.

-- Needed to mix "same bed" (=) and "overlapping time" (&&) in one exclusion constraint. A trusted extension, so the
-- database owner may create it.
CREATE EXTENSION IF NOT EXISTS btree_gist WITH SCHEMA ipd;

CREATE TABLE ipd.ward (
    id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    code         varchar(50)  NOT NULL,   -- what core.user_ward.ward_code holds
    name         varchar(200) NOT NULL,
    ward_type    varchar(20)  NOT NULL,
    sex_code     varchar(49),             -- null: not limited to one sex
    active       boolean      NOT NULL DEFAULT true,
    created_at   timestamptz  NOT NULL DEFAULT now(),
    lock_version bigint       NOT NULL DEFAULT 0,
    CONSTRAINT ward_code_key UNIQUE (code),
    CONSTRAINT ward_code CHECK (btrim(code) <> ''),
    CONSTRAINT ward_name CHECK (btrim(name) <> ''),
    CONSTRAINT ward_ward_type CHECK (ward_type IN ('PAYING', 'NON_PAYING'))
);

CREATE TABLE ipd.room (
    id              bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    ward_id         bigint      NOT NULL REFERENCES ipd.ward (id),
    room_no         varchar(20) NOT NULL,
    air_conditioned boolean     NOT NULL,
    active          boolean     NOT NULL DEFAULT true,
    lock_version    bigint      NOT NULL DEFAULT 0,
    CONSTRAINT room_no_key UNIQUE (ward_id, room_no),
    CONSTRAINT room_no CHECK (btrim(room_no) <> '')
);

-- state is what the bed board shows. The workflows that change it keep it in step with the allocations (AHMS-79).
CREATE TABLE ipd.bed (
    id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    room_id      bigint      NOT NULL REFERENCES ipd.room (id),
    bed_no       varchar(20) NOT NULL,
    state        varchar(20) NOT NULL DEFAULT 'FREE',
    active       boolean     NOT NULL DEFAULT true,
    lock_version bigint      NOT NULL DEFAULT 0,
    CONSTRAINT bed_no_key UNIQUE (room_id, bed_no),
    CONSTRAINT bed_no CHECK (btrim(bed_no) <> ''),
    CONSTRAINT bed_state CHECK (state IN ('FREE', 'RESERVED', 'OCCUPIED', 'CLEANING', 'BLOCKED'))
);

CREATE TABLE ipd.admission (
    id                      bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    admission_no            varchar(60)  NOT NULL,   -- format undecided; issued by the admission workflow (AHMS-82)
    patient_id              bigint       NOT NULL REFERENCES patient.patient (id),
    doctor_id               bigint       NOT NULL REFERENCES opd.doctor_profile (id),
    ward_type               varchar(20)  NOT NULL,   -- paying or non-paying inpatient
    package_id              bigint,
    admitted_at             timestamptz  NOT NULL,
    expected_discharge_date date,
    status                  varchar(20)  NOT NULL DEFAULT 'ADMITTED',
    discharged_at           timestamptz,
    advance_payment_id      bigint,
    created_by              varchar(100) NOT NULL,
    created_at              timestamptz  NOT NULL DEFAULT now(),
    lock_version            bigint       NOT NULL DEFAULT 0,
    CONSTRAINT admission_admission_no_key UNIQUE (admission_no),
    CONSTRAINT admission_admission_no CHECK (btrim(admission_no) <> ''),
    CONSTRAINT admission_ward_type CHECK (ward_type IN ('PAYING', 'NON_PAYING')),
    CONSTRAINT admission_status CHECK (status IN ('ADMITTED', 'DISCHARGED')),
    CONSTRAINT admission_discharge CHECK ((status = 'DISCHARGED') = (discharged_at IS NOT NULL)),
    CONSTRAINT admission_discharge_time CHECK (discharged_at >= admitted_at)
);

CREATE UNIQUE INDEX admission_one_open_per_patient ON ipd.admission (patient_id) WHERE status = 'ADMITTED';
CREATE INDEX admission_patient_id_idx ON ipd.admission (patient_id);
CREATE INDEX admission_doctor_id_idx ON ipd.admission (doctor_id);

-- One stretch of time in one bed. It is active while "during" has no upper bound.
CREATE TABLE ipd.bed_allocation (
    id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    admission_id bigint       NOT NULL REFERENCES ipd.admission (id),
    bed_id       bigint       NOT NULL REFERENCES ipd.bed (id),
    during       tstzrange    NOT NULL,
    created_by   varchar(100) NOT NULL,
    created_at   timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT bed_allocation_during CHECK (NOT isempty(during) AND NOT lower_inf(during)
        AND lower_inc(during) AND NOT upper_inc(during)),
    CONSTRAINT bed_allocation_bed_no_overlap EXCLUDE USING gist (bed_id WITH =, during WITH &&),
    CONSTRAINT bed_allocation_admission_no_overlap EXCLUDE USING gist (admission_id WITH =, during WITH &&),
    CONSTRAINT bed_allocation_admission_key UNIQUE (id, admission_id)   -- lets bed_move name both together
);

CREATE TABLE ipd.bed_move (
    id                 bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    admission_id       bigint       NOT NULL REFERENCES ipd.admission (id),
    from_allocation_id bigint       NOT NULL,
    to_allocation_id   bigint       NOT NULL,
    reason             varchar(500),
    moved_by           varchar(100) NOT NULL,
    moved_at           timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT bed_move_from_fk FOREIGN KEY (from_allocation_id, admission_id)
        REFERENCES ipd.bed_allocation (id, admission_id),
    CONSTRAINT bed_move_to_fk FOREIGN KEY (to_allocation_id, admission_id)
        REFERENCES ipd.bed_allocation (id, admission_id),
    CONSTRAINT bed_move_from_key UNIQUE (from_allocation_id),
    CONSTRAINT bed_move_to_key UNIQUE (to_allocation_id),
    CONSTRAINT bed_move_beds CHECK (from_allocation_id <> to_allocation_id),
    CONSTRAINT bed_move_reason CHECK (btrim(reason) <> '')
);

CREATE INDEX bed_move_admission_id_idx ON ipd.bed_move (admission_id);

-- Time away from the ward. It does not release the bed.
CREATE TABLE ipd.leave (
    id                 bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    admission_id       bigint       NOT NULL REFERENCES ipd.admission (id),
    left_at            timestamptz  NOT NULL,
    expected_return_at timestamptz,
    returned_at        timestamptz,
    reason             varchar(500) NOT NULL,
    recorded_by        varchar(100) NOT NULL,
    created_at         timestamptz  NOT NULL DEFAULT now(),
    lock_version       bigint       NOT NULL DEFAULT 0,
    CONSTRAINT leave_reason CHECK (btrim(reason) <> ''),
    CONSTRAINT leave_expected_return CHECK (expected_return_at > left_at),
    CONSTRAINT leave_returned CHECK (returned_at > left_at)
);

CREATE UNIQUE INDEX leave_one_open_per_admission ON ipd.leave (admission_id) WHERE returned_at IS NULL;
CREATE INDEX leave_admission_id_idx ON ipd.leave (admission_id);

-- Inpatient history is never deleted.
CREATE FUNCTION ipd.refuse_delete() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'ipd.% rows cannot be deleted', TG_TABLE_NAME USING ERRCODE = 'restrict_violation';
END;
$$;

CREATE TRIGGER admission_no_delete BEFORE DELETE ON ipd.admission
    FOR EACH ROW EXECUTE FUNCTION ipd.refuse_delete();
CREATE TRIGGER admission_no_truncate BEFORE TRUNCATE ON ipd.admission
    FOR EACH STATEMENT EXECUTE FUNCTION ipd.refuse_delete();
CREATE TRIGGER bed_allocation_no_delete BEFORE DELETE ON ipd.bed_allocation
    FOR EACH ROW EXECUTE FUNCTION ipd.refuse_delete();
CREATE TRIGGER bed_allocation_no_truncate BEFORE TRUNCATE ON ipd.bed_allocation
    FOR EACH STATEMENT EXECUTE FUNCTION ipd.refuse_delete();
CREATE TRIGGER bed_move_no_change BEFORE UPDATE OR DELETE ON ipd.bed_move
    FOR EACH ROW EXECUTE FUNCTION ipd.refuse_delete();
CREATE TRIGGER bed_move_no_truncate BEFORE TRUNCATE ON ipd.bed_move
    FOR EACH STATEMENT EXECUTE FUNCTION ipd.refuse_delete();
CREATE TRIGGER leave_no_delete BEFORE DELETE ON ipd.leave
    FOR EACH ROW EXECUTE FUNCTION ipd.refuse_delete();
CREATE TRIGGER leave_no_truncate BEFORE TRUNCATE ON ipd.leave
    FOR EACH STATEMENT EXECUTE FUNCTION ipd.refuse_delete();

-- The layout keeps its place, so past allocations keep their meaning.
CREATE FUNCTION ipd.ward_protect() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF (NEW.code, NEW.ward_type) IS DISTINCT FROM (OLD.code, OLD.ward_type) THEN
        RAISE EXCEPTION 'ward code and kind cannot change' USING ERRCODE = 'restrict_violation';
    END IF;
    IF OLD.active AND NOT NEW.active AND EXISTS (SELECT 1 FROM ipd.bed_allocation al JOIN ipd.bed b ON b.id = al.bed_id
            JOIN ipd.room r ON r.id = b.room_id WHERE r.ward_id = NEW.id AND upper_inf(al.during)) THEN
        RAISE EXCEPTION 'an occupied ward cannot be deactivated' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER ward_protect BEFORE UPDATE ON ipd.ward FOR EACH ROW EXECUTE FUNCTION ipd.ward_protect();

CREATE FUNCTION ipd.room_protect() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.ward_id <> OLD.ward_id THEN
        RAISE EXCEPTION 'a room stays in its ward' USING ERRCODE = 'restrict_violation';
    END IF;
    IF OLD.active AND NOT NEW.active AND EXISTS (SELECT 1 FROM ipd.bed_allocation al JOIN ipd.bed b ON b.id = al.bed_id
            WHERE b.room_id = NEW.id AND upper_inf(al.during)) THEN
        RAISE EXCEPTION 'an occupied room cannot be deactivated' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER room_protect BEFORE UPDATE ON ipd.room FOR EACH ROW EXECUTE FUNCTION ipd.room_protect();

-- A paying room has one patient, so one active bed. The room row is locked so two new beds cannot both pass.
CREATE FUNCTION ipd.bed_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    kind varchar(20);
BEGIN
    IF TG_OP = 'UPDATE' AND NEW.room_id <> OLD.room_id THEN
        RAISE EXCEPTION 'a bed stays in its room' USING ERRCODE = 'restrict_violation';
    END IF;
    IF NOT NEW.active THEN
        IF TG_OP = 'UPDATE' AND EXISTS (SELECT 1 FROM ipd.bed_allocation
                WHERE bed_id = NEW.id AND upper_inf(during)) THEN
            RAISE EXCEPTION 'an occupied bed cannot be deactivated' USING ERRCODE = 'check_violation';
        END IF;
        RETURN NEW;
    END IF;
    -- Only a bed joining or rejoining the room can break the rule. A change of state takes no room lock, so two
    -- admissions to one shared room cannot deadlock on it.
    IF TG_OP = 'UPDATE' THEN
        IF OLD.active THEN
            RETURN NEW;
        END IF;
    END IF;
    SELECT w.ward_type INTO kind FROM ipd.room r JOIN ipd.ward w ON w.id = r.ward_id
        WHERE r.id = NEW.room_id FOR UPDATE OF r;
    IF kind = 'PAYING' AND EXISTS (SELECT 1 FROM ipd.bed
            WHERE room_id = NEW.room_id AND active AND id IS DISTINCT FROM NEW.id) THEN
        RAISE EXCEPTION 'a paying room has one bed' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER bed_guard BEFORE INSERT OR UPDATE ON ipd.bed FOR EACH ROW EXECUTE FUNCTION ipd.bed_guard();

CREATE FUNCTION ipd.admission_protect() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF (NEW.id, NEW.admission_no, NEW.patient_id, NEW.admitted_at, NEW.created_by, NEW.created_at)
        IS DISTINCT FROM (OLD.id, OLD.admission_no, OLD.patient_id, OLD.admitted_at, OLD.created_by, OLD.created_at)
    THEN
        RAISE EXCEPTION 'admission number, patient and start cannot change' USING ERRCODE = 'restrict_violation';
    END IF;
    IF OLD.status = 'DISCHARGED' AND (NEW.status, NEW.discharged_at, NEW.ward_type)
        IS DISTINCT FROM (OLD.status, OLD.discharged_at, OLD.ward_type) THEN
        RAISE EXCEPTION 'admission is closed' USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER admission_protect BEFORE UPDATE ON ipd.admission
    FOR EACH ROW EXECUTE FUNCTION ipd.admission_protect();

-- A new allocation: open-ended and already started, for an open admission, in a bed in use in a ward of its kind. The admission row is share-locked so a
-- discharge cannot slip past it, and the bed row is locked so a parallel allocation waits and then gets the exclusion
-- error rather than a deadlock. Afterwards only the end may be set, once, and not in the future: an end that is still
-- to come would free the patient's bed on paper while keeping it taken.
CREATE FUNCTION ipd.bed_allocation_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    patient_kind varchar(20);
    admission_status varchar(20);
    bed_kind varchar(20);
    in_use boolean;
BEGIN
    IF TG_OP = 'UPDATE' THEN
        IF (NEW.id, NEW.admission_id, NEW.bed_id, NEW.created_by, NEW.created_at)
                IS DISTINCT FROM (OLD.id, OLD.admission_id, OLD.bed_id, OLD.created_by, OLD.created_at)
            OR lower(NEW.during) IS DISTINCT FROM lower(OLD.during)
            OR NOT upper_inf(OLD.during) OR upper_inf(NEW.during) THEN
            RAISE EXCEPTION 'only closing an open allocation is allowed' USING ERRCODE = 'restrict_violation';
        END IF;
        IF upper(NEW.during) > clock_timestamp() THEN
            RAISE EXCEPTION 'an allocation is closed no later than now' USING ERRCODE = 'check_violation';
        END IF;
        RETURN NEW;
    END IF;
    IF NOT upper_inf(NEW.during) THEN
        RAISE EXCEPTION 'an allocation must start open-ended' USING ERRCODE = 'check_violation';
    END IF;
    IF lower(NEW.during) > clock_timestamp() THEN
        RAISE EXCEPTION 'an allocation cannot start in the future' USING ERRCODE = 'check_violation';
    END IF;
    SELECT a.ward_type, a.status INTO patient_kind, admission_status
        FROM ipd.admission a WHERE a.id = NEW.admission_id FOR SHARE;
    IF admission_status <> 'ADMITTED' THEN
        RAISE EXCEPTION 'not an open admission' USING ERRCODE = 'check_violation';
    END IF;
    SELECT w.ward_type, b.active AND r.active AND w.active INTO bed_kind, in_use FROM ipd.bed b JOIN ipd.room r ON r.id = b.room_id
        JOIN ipd.ward w ON w.id = r.ward_id WHERE b.id = NEW.bed_id
        FOR NO KEY UPDATE OF b FOR SHARE OF r, w;   -- so neither can be deactivated until this commits
    IF NOT in_use THEN
        RAISE EXCEPTION 'the bed, its room or its ward is not in use' USING ERRCODE = 'check_violation';
    END IF;
    IF bed_kind <> patient_kind THEN
        RAISE EXCEPTION 'ward kind does not match the admission' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER bed_allocation_guard BEFORE INSERT OR UPDATE ON ipd.bed_allocation
    FOR EACH ROW EXECUTE FUNCTION ipd.bed_allocation_guard();

-- Checked at commit, so the steps of a discharge or a move may come in any order within one transaction.
CREATE FUNCTION ipd.bed_allocation_release_check() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM ipd.admission WHERE id = NEW.admission_id AND status = 'DISCHARGED')
        AND NOT EXISTS (SELECT 1 FROM ipd.bed_move WHERE from_allocation_id = NEW.id) THEN
        RAISE EXCEPTION 'a bed is released only by a discharge or a recorded bed move'
            USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NULL;
END;
$$;
CREATE CONSTRAINT TRIGGER bed_allocation_release_check AFTER UPDATE ON ipd.bed_allocation
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION ipd.bed_allocation_release_check();

CREATE FUNCTION ipd.admission_discharge_check() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.status = 'DISCHARGED' AND EXISTS (SELECT 1 FROM ipd.bed_allocation
            WHERE admission_id = NEW.id AND upper_inf(during)) THEN
        RAISE EXCEPTION 'a discharged admission still holds a bed' USING ERRCODE = 'restrict_violation';
    END IF;
    -- After a change of kind, the bed held at commit must be in a ward of the new kind.
    IF NEW.ward_type <> OLD.ward_type AND EXISTS (SELECT 1 FROM ipd.bed_allocation al
            JOIN ipd.bed b ON b.id = al.bed_id JOIN ipd.room r ON r.id = b.room_id JOIN ipd.ward w ON w.id = r.ward_id
            WHERE al.admission_id = NEW.id AND upper_inf(al.during) AND w.ward_type <> NEW.ward_type) THEN
        RAISE EXCEPTION 'ward kind does not match the admission' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
END;
$$;
CREATE CONSTRAINT TRIGGER admission_discharge_check AFTER UPDATE ON ipd.admission
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION ipd.admission_discharge_check();

CREATE FUNCTION ipd.bed_move_check() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    -- An open "from" has no upper bound, so it fails here too.
    IF NOT EXISTS (SELECT 1 FROM ipd.bed_allocation f, ipd.bed_allocation t
            WHERE f.id = NEW.from_allocation_id AND t.id = NEW.to_allocation_id
                AND upper(f.during) <= lower(t.during)) THEN
        RAISE EXCEPTION 'a bed move goes from a closed allocation to a later one' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
END;
$$;
CREATE CONSTRAINT TRIGGER bed_move_check AFTER INSERT ON ipd.bed_move
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION ipd.bed_move_check();

-- Leave is history: it starts on an open admission, and afterwards only the expected return may change and the return
-- be recorded, once. A returned leave never changes.
CREATE FUNCTION ipd.leave_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    admission_status varchar(20);
BEGIN
    IF TG_OP = 'UPDATE' THEN
        IF OLD.returned_at IS NOT NULL
            OR (NEW.id, NEW.admission_id, NEW.left_at, NEW.reason, NEW.recorded_by, NEW.created_at)
                IS DISTINCT FROM (OLD.id, OLD.admission_id, OLD.left_at, OLD.reason, OLD.recorded_by, OLD.created_at)
        THEN
            RAISE EXCEPTION 'only the return of an open leave may be recorded' USING ERRCODE = 'restrict_violation';
        END IF;
        RETURN NEW;
    END IF;
    SELECT status INTO admission_status FROM ipd.admission WHERE id = NEW.admission_id FOR SHARE;
    IF admission_status <> 'ADMITTED' THEN
        RAISE EXCEPTION 'not an open admission' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER leave_guard BEFORE INSERT OR UPDATE ON ipd.leave FOR EACH ROW EXECUTE FUNCTION ipd.leave_guard();

-- The triggers also stop a superuser; this removes the rights from the table owner, as for other history tables.
REVOKE DELETE, TRUNCATE ON ipd.admission, ipd.bed_allocation, ipd.leave FROM PUBLIC, CURRENT_USER;
REVOKE UPDATE, DELETE, TRUNCATE ON ipd.bed_move FROM PUBLIC, CURRENT_USER;
