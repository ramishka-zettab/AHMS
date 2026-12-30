-- Offline window (AHMS-272): an admission or a discharge counts as a change of the patient, as a booking or visit does
-- (V036), so the patient reaches the computers at their next sync. No rows are marked here: nothing writes admissions
-- before this.

CREATE CONSTRAINT TRIGGER admission_mark_patient_changed AFTER INSERT OR UPDATE ON ipd.admission
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION patient.mark_patient_changed();
