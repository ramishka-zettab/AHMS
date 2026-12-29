-- Offline window (AHMS-256): a booking or a visit counts as a change of the patient, so someone seen or booked
-- recently stays on the computers even when their own record has not changed.

CREATE CONSTRAINT TRIGGER appointment_mark_patient_changed AFTER INSERT OR UPDATE ON opd.appointment
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION patient.mark_patient_changed();
CREATE CONSTRAINT TRIGGER visit_mark_patient_changed AFTER INSERT OR UPDATE ON opd.visit
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION patient.mark_patient_changed();

-- Those already on file. A new version, so that computers which are up to date receive them too; the date stays that
-- of the booking or visit, not of this migration.
DO $$
DECLARE
    seen record;
BEGIN
    FOR seen IN
        SELECT m.entity_id AS patient_id, greatest(m.changed_at, max(x.at)) AS at
        FROM sync.change_mark m
        JOIN (SELECT patient_id, created_at AS at FROM opd.appointment
              UNION ALL
              SELECT patient_id, created_at FROM opd.visit) x ON x.patient_id = m.entity_id
        WHERE m.entity = 'patient'
        GROUP BY m.entity_id, m.changed_at
        HAVING max(x.at) > m.changed_at
        ORDER BY m.entity_id
    LOOP
        PERFORM sync.mark_change('patient', seen.patient_id);
        UPDATE sync.change_mark SET changed_at = seen.at WHERE entity = 'patient' AND entity_id = seen.patient_id;
    END LOOP;
END;
$$;
