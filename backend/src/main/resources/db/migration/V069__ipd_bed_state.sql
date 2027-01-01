-- Ward setup and bed states (AHMS-74, AHMS-79): names that are unique whatever their case, the history of bed states with
-- its reasons, and the rules that keep a bed's state in step with its patient.
-- Stops when two wards, rooms of a ward or beds of a room differ only in case: an admin must rename one first.

CREATE UNIQUE INDEX ward_lower_code_key ON ipd.ward (lower(code));
CREATE UNIQUE INDEX ward_lower_name_key ON ipd.ward (lower(btrim(name)));
CREATE UNIQUE INDEX room_ward_id_lower_room_no_key ON ipd.room (ward_id, lower(btrim(room_no)));
CREATE UNIQUE INDEX bed_room_id_lower_bed_no_key ON ipd.bed (room_id, lower(btrim(bed_no)));

-- What a person changed on a bed. What an allocation changes is told by the allocation itself.
CREATE TABLE ipd.bed_state_change (
    id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    bed_id     bigint       NOT NULL REFERENCES ipd.bed (id),
    from_state varchar(20)  NOT NULL,
    to_state   varchar(20)  NOT NULL,
    reason     varchar(200),
    changed_by varchar(100) NOT NULL,
    event_at   timestamptz  NOT NULL,                  -- when it happened, also on an offline computer
    entered_at timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT bed_state_change_step CHECK ((from_state, to_state) IN (('FREE', 'RESERVED'), ('FREE', 'BLOCKED'),
        ('RESERVED', 'FREE'), ('RESERVED', 'BLOCKED'), ('CLEANING', 'FREE'), ('CLEANING', 'BLOCKED'),
        ('BLOCKED', 'FREE'))),
    CONSTRAINT bed_state_change_reason CHECK (btrim(reason) <> ''),
    -- Reserving, blocking and unblocking say why.
    CONSTRAINT bed_state_change_reason_given CHECK (reason IS NOT NULL
        OR (to_state = 'FREE' AND from_state <> 'BLOCKED'))
);

CREATE INDEX bed_state_change_bed_id_idx ON ipd.bed_state_change (bed_id, id);

CREATE TRIGGER bed_state_change_no_change BEFORE UPDATE OR DELETE ON ipd.bed_state_change
    FOR EACH ROW EXECUTE FUNCTION ipd.refuse_delete();
CREATE TRIGGER bed_state_change_no_truncate BEFORE TRUNCATE ON ipd.bed_state_change
    FOR EACH STATEMENT EXECUTE FUNCTION ipd.refuse_delete();
REVOKE UPDATE, DELETE, TRUNCATE ON ipd.bed_state_change FROM PUBLIC, CURRENT_USER;

-- Beds that already have a patient, or wrongly say so.
UPDATE ipd.bed b SET state = 'OCCUPIED' WHERE state <> 'OCCUPIED'
    AND EXISTS (SELECT 1 FROM ipd.bed_allocation WHERE bed_id = b.id AND upper_inf(during));
UPDATE ipd.bed b SET state = 'CLEANING' WHERE state = 'OCCUPIED'
    AND NOT EXISTS (SELECT 1 FROM ipd.bed_allocation WHERE bed_id = b.id AND upper_inf(during));

-- Names the state a bed is in now, new at every change. A person's change says which one they saw, so it never lands on a
-- later reservation or cleaning that only looks the same.
ALTER TABLE ipd.bed ADD COLUMN state_mark uuid NOT NULL DEFAULT gen_random_uuid();

-- A bed is occupied exactly while it has an active allocation.
CREATE FUNCTION ipd.bed_state_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF (NEW.state = 'OCCUPIED') <> EXISTS (SELECT 1 FROM ipd.bed_allocation
            WHERE bed_id = NEW.id AND upper_inf(during)) THEN
        RAISE EXCEPTION 'a bed is occupied exactly while it has a patient' USING ERRCODE = 'check_violation';
    END IF;
    IF TG_OP = 'UPDATE' THEN
        IF NEW.state <> OLD.state AND NEW.state_mark = OLD.state_mark THEN
            NEW.state_mark := gen_random_uuid();
        END IF;
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER bed_state_guard BEFORE INSERT OR UPDATE OF state ON ipd.bed
    FOR EACH ROW EXECUTE FUNCTION ipd.bed_state_guard();

-- The patient's arrival occupies the bed; their leaving, by discharge or move, sends it to cleaning.
CREATE FUNCTION ipd.bed_allocation_sets_state() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    UPDATE ipd.bed SET state = CASE WHEN upper_inf(NEW.during) THEN 'OCCUPIED' ELSE 'CLEANING' END
        WHERE id = NEW.bed_id;
    RETURN NULL;
END;
$$;
CREATE TRIGGER bed_allocation_sets_state AFTER INSERT OR UPDATE ON ipd.bed_allocation
    FOR EACH ROW EXECUTE FUNCTION ipd.bed_allocation_sets_state();

-- As in V048, and: a blocked bed or one being cleaned takes no patient, and closing an allocation locks the bed first,
-- the same order as a new allocation, so the two cannot deadlock.
CREATE OR REPLACE FUNCTION ipd.bed_allocation_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    patient_kind varchar(20);
    admission_status varchar(20);
    bed_kind varchar(20);
    bed_state varchar(20);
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
        PERFORM 1 FROM ipd.bed WHERE id = NEW.bed_id FOR NO KEY UPDATE;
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
    SELECT w.ward_type, b.active AND r.active AND w.active, b.state INTO bed_kind, in_use, bed_state
        FROM ipd.bed b JOIN ipd.room r ON r.id = b.room_id
        JOIN ipd.ward w ON w.id = r.ward_id WHERE b.id = NEW.bed_id
        FOR NO KEY UPDATE OF b FOR SHARE OF r, w;   -- so neither can be deactivated until this commits
    IF NOT in_use THEN
        RAISE EXCEPTION 'the bed, its room or its ward is not in use' USING ERRCODE = 'check_violation';
    END IF;
    IF bed_kind <> patient_kind THEN
        RAISE EXCEPTION 'ward kind does not match the admission' USING ERRCODE = 'check_violation';
    END IF;
    -- An occupied bed is refused by bed_allocation_bed_no_overlap.
    IF bed_state IN ('BLOCKED', 'CLEANING') THEN
        RAISE EXCEPTION 'the bed is blocked or being cleaned' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$;
