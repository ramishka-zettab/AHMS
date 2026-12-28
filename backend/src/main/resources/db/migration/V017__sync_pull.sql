-- Offline pull (AHMS-19): one row per record saying when it last changed, so a computer can ask for what is new.
-- Holds identifiers only, never record contents.
--
-- Versions come from a one-row counter, not a sequence: the row stays locked until commit, so versions become visible
-- in the order they were handed out and a cursor never passes a change that commits late. The triggers are deferred
-- to commit time, so the counter is the last lock a transaction takes and it is held only briefly.

CREATE TABLE sync.change_counter (
    id           boolean PRIMARY KEY DEFAULT true CONSTRAINT change_counter_one_row CHECK (id),
    last_version bigint  NOT NULL
);

-- One row per version ever handed out, with a random token. A cursor carries its version's token, so after a restore,
-- when version numbers are handed out again, an old cursor no longer matches. Never pruned: a pruned row would only
-- force the computers that stopped there to pull from the start.
CREATE TABLE sync.change_version (
    version bigint PRIMARY KEY,
    token   uuid   NOT NULL DEFAULT gen_random_uuid()
);

CREATE TABLE sync.change_mark (
    entity     varchar(50) NOT NULL,
    entity_id  bigint      NOT NULL,
    version    bigint      NOT NULL CONSTRAINT change_mark_version_key UNIQUE,
    changed_at timestamptz NOT NULL,
    PRIMARY KEY (entity, entity_id)
);

CREATE FUNCTION sync.mark_change(p_entity varchar, p_id bigint) RETURNS void
    LANGUAGE plpgsql AS $$
DECLARE
    next_version bigint;
BEGIN
    UPDATE sync.change_counter SET last_version = last_version + 1 RETURNING last_version INTO next_version;
    INSERT INTO sync.change_version (version) VALUES (next_version);
    INSERT INTO sync.change_mark (entity, entity_id, version, changed_at)
    VALUES (p_entity, p_id, next_version, clock_timestamp())
    ON CONFLICT (entity, entity_id) DO UPDATE SET version = EXCLUDED.version, changed_at = EXCLUDED.changed_at;
END;
$$;

-- Patients already on file, dated by the newest thing recorded about them.
INSERT INTO sync.change_mark (entity, entity_id, version, changed_at)
SELECT 'patient', p.id, row_number() OVER (ORDER BY p.id), greatest(p.created_at,
    (SELECT max(created_at) FROM patient.patient_contact c WHERE c.patient_id = p.id),
    (SELECT max(created_at) FROM patient.emergency_contact e WHERE e.patient_id = p.id),
    (SELECT max(recorded_at) FROM patient.allergy a WHERE a.patient_id = p.id),
    (SELECT max(created_at) FROM patient.consent s WHERE s.patient_id = p.id))
FROM patient.patient p;
INSERT INTO sync.change_version (version) SELECT version FROM sync.change_mark;

INSERT INTO sync.change_counter (last_version) SELECT coalesce(max(version), 0) FROM sync.change_mark;

CREATE FUNCTION patient.mark_patient_changed() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    IF TG_TABLE_NAME = 'patient' THEN
        PERFORM sync.mark_change('patient', NEW.id);
    ELSE
        PERFORM sync.mark_change('patient', NEW.patient_id);
    END IF;
    RETURN NULL;
END;
$$;

CREATE CONSTRAINT TRIGGER patient_mark_change AFTER INSERT OR UPDATE ON patient.patient
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION patient.mark_patient_changed();
CREATE CONSTRAINT TRIGGER patient_contact_mark_change AFTER INSERT OR UPDATE ON patient.patient_contact
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION patient.mark_patient_changed();
CREATE CONSTRAINT TRIGGER emergency_contact_mark_change AFTER INSERT OR UPDATE ON patient.emergency_contact
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION patient.mark_patient_changed();
CREATE CONSTRAINT TRIGGER allergy_mark_change AFTER INSERT OR UPDATE ON patient.allergy
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION patient.mark_patient_changed();
CREATE CONSTRAINT TRIGGER consent_mark_change AFTER INSERT OR UPDATE ON patient.consent
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION patient.mark_patient_changed();
