package com.zettab.ahms.patient.duplicate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zettab.ahms.settings.SettingKeys;
import com.zettab.ahms.settings.SettingsService;
import com.zettab.ahms.settings.TestSettings;
import com.zettab.ahms.support.PostgresIntegrationTest;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** AHMS-56: checkPatient flags likely pairs once, from the weights in the database, and audits each flag. */
class DuplicateCheckServiceIT extends PostgresIntegrationTest {

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    DuplicateCheckService service;

    @Autowired
    SettingsService settings;

    private DuplicateFixtures fixtures() {
        return new DuplicateFixtures(jdbc);
    }

    private List<Map<String, Object>> flagsOf(long patientId) {
        return jdbc.queryForList("SELECT id, patient_id, candidate_patient_id, score, status, array_to_string(reasons, ',') "
            + "AS reasons FROM patient.duplicate_flag WHERE patient_id = ? OR candidate_patient_id = ?", patientId,
            patientId);
    }

    private void setRule(String key, int value) {
        TestSettings.set(jdbc, settings, key, String.valueOf(value));
    }

    @Test
    void twoPatientsWithTheSameNameAndBirthDateGetOneOpenFlagScoredEightyFive() {
        DuplicateFixtures f = fixtures();
        String first = DuplicateFixtures.uniqueName();
        String last = DuplicateFixtures.uniqueName();
        LocalDate dob = DuplicateFixtures.uniqueDob();
        long existing = f.patient(first, last, dob, DuplicateFixtures.uniqueMobile(), DuplicateFixtures.uniqueNic());
        long incoming = f.patient(first.toUpperCase(), last, dob, DuplicateFixtures.uniqueMobile(),
            DuplicateFixtures.uniqueNic());

        List<Long> created = service.checkPatient(incoming);

        assertThat(created).hasSize(1);
        List<Map<String, Object>> flags = flagsOf(incoming);
        assertThat(flags).hasSize(1);
        Map<String, Object> flag = flags.get(0);
        assertThat(flag.get("status")).isEqualTo("OPEN");
        assertThat(flag.get("score")).isEqualTo(85);
        assertThat(flag.get("reasons")).isEqualTo("SAME_NAME,SAME_DOB");
        assertThat(flag.get("patient_id")).isEqualTo(incoming);
        assertThat(flag.get("candidate_patient_id")).isEqualTo(existing);
    }

    @Test
    void checkingAgainAddsNoSecondFlagFromEitherSide() {
        DuplicateFixtures f = fixtures();
        String first = DuplicateFixtures.uniqueName();
        LocalDate dob = DuplicateFixtures.uniqueDob();
        long a = f.patient(first, "Same", dob, null, null);
        long b = f.patient(first, "Same", dob, null, null);

        assertThat(service.checkPatient(b)).hasSize(1);
        assertThat(service.checkPatient(b)).isEmpty();
        assertThat(service.checkPatient(a)).isEmpty();

        assertThat(flagsOf(a)).hasSize(1);
    }

    @Test
    void anUnrelatedPatientGetsNoFlag() {
        DuplicateFixtures f = fixtures();
        f.loner();
        long unrelated = f.loner();

        assertThat(service.checkPatient(unrelated)).isEmpty();
        assertThat(flagsOf(unrelated)).isEmpty();
    }

    @Test
    void aTypoInBothNamePartsIsStillFlaggedAsASimilarName() {
        DuplicateFixtures f = fixtures();
        String first = DuplicateFixtures.uniqueName();
        String last = DuplicateFixtures.uniqueName();
        long existing = f.patient(first, last, DuplicateFixtures.uniqueDob(), null, null);
        long incoming = f.patient(first + "x", last.substring(0, last.length() - 1), DuplicateFixtures.uniqueDob(),
            null, null);

        assertThat(service.checkPatient(incoming)).hasSize(1);
        List<Map<String, Object>> flags = flagsOf(existing);
        assertThat(flags).hasSize(1);
        assertThat(flags.get(0).get("reasons")).isEqualTo("SIMILAR_NAME");
    }

    @Test
    void namesThatDifferOnlyByPunctuationCaseAndSpacesAreTheSameName() {
        DuplicateFixtures f = fixtures();
        String first = DuplicateFixtures.uniqueName();
        String last = DuplicateFixtures.uniqueName();
        long existing = f.patient(first.toLowerCase(), last.toLowerCase(), DuplicateFixtures.uniqueDob(), null, null);
        long incoming = f.patient(" " + first.toUpperCase() + ". ", last.toUpperCase(), DuplicateFixtures.uniqueDob(),
            null, null);

        assertThat(service.checkPatient(incoming)).hasSize(1);
        List<Map<String, Object>> flags = flagsOf(existing);
        assertThat(flags).hasSize(1);
        assertThat(flags.get(0).get("reasons")).isEqualTo("SAME_NAME");
    }

    @Test
    void aClearlyDifferentNameWithNothingElseSharedGetsNoFlag() {
        DuplicateFixtures f = fixtures();
        f.patient(DuplicateFixtures.uniqueName(), DuplicateFixtures.uniqueName(), DuplicateFixtures.uniqueDob(), null,
            null);
        long other = f.patient(DuplicateFixtures.uniqueName(), DuplicateFixtures.uniqueName(),
            DuplicateFixtures.uniqueDob(), null, null);

        assertThat(service.checkPatient(other)).isEmpty();
    }

    @Test
    void aSharedNicAloneIsFlaggedAndAMissingOneIsNot() {
        DuplicateFixtures f = fixtures();
        String nic = DuplicateFixtures.uniqueNic();
        long a = f.patient(DuplicateFixtures.uniqueName(), "A", DuplicateFixtures.uniqueDob(), null, nic);
        long b = f.patient(DuplicateFixtures.uniqueName(), "B", DuplicateFixtures.uniqueDob(), null, nic.toLowerCase());
        long noNicOne = f.patient(DuplicateFixtures.uniqueName(), "C", DuplicateFixtures.uniqueDob(), null, null);
        long noNicTwo = f.patient(DuplicateFixtures.uniqueName(), "D", DuplicateFixtures.uniqueDob(), null, null);

        assertThat(service.checkPatient(b)).hasSize(1);
        assertThat(flagsOf(a).get(0).get("score")).isEqualTo(70);
        assertThat(service.checkPatient(noNicTwo)).isEmpty();
        assertThat(flagsOf(noNicOne)).isEmpty();
    }

    @Test
    void changingARuleSettingChangesTheResult() {
        DuplicateFixtures f = fixtures();
        LocalDate dob = DuplicateFixtures.uniqueDob();
        long a = f.patient(DuplicateFixtures.uniqueName(), "A", dob, null, null);
        long b = f.patient(DuplicateFixtures.uniqueName(), "B", dob, null, null);
        int threshold = settings.integer(SettingKeys.LIMITS_DUPLICATE_FLAG_THRESHOLD).orElseThrow();
        int sameDob = settings.integer(SettingKeys.LIMITS_DUPLICATE_SAME_DOB).orElseThrow();
        try {
            setRule(SettingKeys.LIMITS_DUPLICATE_FLAG_THRESHOLD, 31);
            assertThat(service.checkPatient(b)).isEmpty();

            setRule(SettingKeys.LIMITS_DUPLICATE_FLAG_THRESHOLD, threshold);
            setRule(SettingKeys.LIMITS_DUPLICATE_SAME_DOB, 45);
            assertThat(service.checkPatient(b)).hasSize(1);
            assertThat(flagsOf(a).get(0).get("score")).isEqualTo(45);
        } finally {
            setRule(SettingKeys.LIMITS_DUPLICATE_FLAG_THRESHOLD, threshold);
            setRule(SettingKeys.LIMITS_DUPLICATE_SAME_DOB, sameDob);
        }
    }

    @Test
    void everyFlagIsAuditedWithIdsOnly() {
        DuplicateFixtures f = fixtures();
        String first = DuplicateFixtures.uniqueName();
        String last = DuplicateFixtures.uniqueName();
        LocalDate dob = DuplicateFixtures.uniqueDob();
        String mobile = DuplicateFixtures.uniqueMobile();
        long existing = f.patient(first, last, dob, mobile, null);
        long incoming = f.patient(first, last, dob, mobile, null);

        long flagId = service.checkPatient(incoming).get(0);

        List<Map<String, Object>> rows = jdbc.queryForList(
            "SELECT user_id, action, details::text AS details FROM audit.audit_event "
                + "WHERE entity = 'duplicate_flag' AND entity_id = ?", String.valueOf(flagId));
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).get("action")).isEqualTo("DUPLICATE_FLAGGED");
        assertThat(rows.get(0).get("user_id")).isEqualTo("system");
        String details = rows.get(0).get("details").toString();
        assertThat(details).contains("\"patientId\"", String.valueOf(incoming), String.valueOf(existing));
        assertThat(details).doesNotContainIgnoringCase(first).doesNotContainIgnoringCase(last).doesNotContain(mobile);
    }

    @Test
    void aCheckLeavesPatientRowsUntouched() {
        DuplicateFixtures f = fixtures();
        LocalDate dob = DuplicateFixtures.uniqueDob();
        long a = f.patient(DuplicateFixtures.uniqueName(), "A", dob, null, null);
        long b = f.patient(DuplicateFixtures.uniqueName(), "B", dob, null, null);
        String before = jdbc.queryForObject("SELECT string_agg(p::text, '|' ORDER BY id) FROM patient.patient p "
            + "WHERE id IN (?, ?)", String.class, a, b);

        service.checkPatient(b);

        assertThat(jdbc.queryForObject("SELECT string_agg(p::text, '|' ORDER BY id) FROM patient.patient p "
            + "WHERE id IN (?, ?)", String.class, a, b)).isEqualTo(before);
    }

    @Test
    void anUnknownPatientIsRejected() {
        assertThatThrownBy(() -> service.checkPatient(-1L)).isInstanceOf(IllegalArgumentException.class);
    }
}
