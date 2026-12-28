package com.zettab.ahms.settings;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.patient.duplicate.DuplicateCheckService;
import com.zettab.ahms.patient.duplicate.DuplicateMatch;
import com.zettab.ahms.patient.duplicate.PatientProfile;
import java.net.http.HttpResponse;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** AHMS-247: an admin changes a duplicate-check weight or the threshold, and the next check uses it. */
class DuplicateSettingsIT extends SettingsItSupport {

    @Autowired
    DuplicateCheckService duplicates;

    @Test
    void aSavedWeightOrThresholdChangesTheNextDuplicateCheck() throws Exception {
        LocalDate dob = LocalDate.of(1700, 1, 1).plusDays(ThreadLocalRandom.current().nextInt(30_000));
        String pid = "S" + UUID.randomUUID().toString().replace("-", "").substring(0, 19);
        jdbc.update("INSERT INTO patient.patient (pid, first_name, sex_code, date_of_birth, preferred_language, "
            + "patient_type_default) VALUES (?, ?, 'MALE', ?, 'EN', 'PAYING')", pid, letters(), dob);
        PatientProfile subject = new PatientProfile(0, letters(), null, dob, null, null);
        assertThat(match(subject, pid)).extracting(DuplicateMatch::score).containsExactly(30);
        String admin = newUser();

        assertThat(save(admin, change("limits.duplicate_same_dob", "45")).statusCode()).isEqualTo(200);

        assertThat(match(subject, pid)).extracting(DuplicateMatch::score).containsExactly(45);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM core.setting_history h JOIN core.setting s "
            + "ON s.id = h.setting_id WHERE s.setting_key = 'limits.duplicate_same_dob' AND h.changed_by = ? "
            + "AND h.old_value = '30' AND h.new_value = '45'", Integer.class, Long.valueOf(admin))).isEqualTo(1);
        assertThat(auditRows(admin)).extracting(row -> row.get("action")).containsExactly("SETTING_CHANGED");

        assertThat(save(admin, change("limits.duplicate_flag_threshold", "46")).statusCode()).isEqualTo(200);

        assertThat(match(subject, pid)).isEmpty();
    }

    /** Seeded values: the highest score two records can reach is max(55, 30) + 30 + 40 + 70 = 195. */
    @Test
    void aThresholdNoPairCanReachIsRefusedAndOneThatCanBeReachedIsNot() throws Exception {
        String admin = newUser();

        refused(save(admin, change("limits.duplicate_flag_threshold", "196")), "limits.duplicate_flag_threshold");
        assertThat(stored("value", "limits.duplicate_flag_threshold")).isEqualTo("30");
        assertThat(auditRows(admin)).isEmpty();

        assertThat(save(admin, change("limits.duplicate_flag_threshold", "195")).statusCode()).isEqualTo(200);
    }

    @Test
    void loweringAWeightBelowTheThresholdIsRefused() throws Exception {
        String admin = newUser();
        assertThat(save(admin, change("limits.duplicate_flag_threshold", "195")).statusCode()).isEqualTo(200);

        refused(save(admin, change("limits.duplicate_same_nic", "69"), change("limits.duplicate_name_max_edits", "3")),
            "limits.duplicate_same_nic");
        assertThat(stored("value", "limits.duplicate_name_max_edits")).isEqualTo("2");
        // The lower of the two name weights is not part of the highest score.
        assertThat(save(admin, change("limits.duplicate_similar_name", "0")).statusCode()).isEqualTo(200);
    }

    @Test
    void theRuleIsCheckedOnTheWholeBatch() throws Exception {
        String admin = newUser();

        // Each of these alone would be refused.
        assertThat(save(admin, change("limits.duplicate_flag_threshold", "200"),
            change("limits.duplicate_same_nic", "75")).statusCode()).isEqualTo(200);
        assertThat(save(admin, change("limits.duplicate_same_nic", "0"),
            change("limits.duplicate_flag_threshold", "125")).statusCode()).isEqualTo(200);
        // And the similar-name weight counts when it is the higher one.
        assertThat(save(admin, change("limits.duplicate_similar_name", "90"),
            change("limits.duplicate_flag_threshold", "160")).statusCode()).isEqualTo(200);
    }

    /** With no edits allowed no name is ever "similar", so that weight cannot be scored. */
    @Test
    void withANameEditLimitOfZeroTheSimilarNameWeightDoesNotCount() throws Exception {
        String admin = newUser();
        assertThat(save(admin, change("limits.duplicate_name_max_edits", "0"),
            change("limits.duplicate_similar_name", "90")).statusCode()).isEqualTo(200);

        refused(save(admin, change("limits.duplicate_flag_threshold", "196")), "limits.duplicate_flag_threshold");
        assertThat(save(admin, change("limits.duplicate_flag_threshold", "195")).statusCode()).isEqualTo(200);
    }

    @Test
    void loweringTheNameEditLimitToZeroIsRefusedWhenTheThresholdNeedsSimilarNames() throws Exception {
        String admin = newUser();
        assertThat(save(admin, change("limits.duplicate_similar_name", "90"),
            change("limits.duplicate_flag_threshold", "230")).statusCode()).isEqualTo(200);

        refused(save(admin, change("limits.duplicate_name_max_edits", "0")), "limits.duplicate_name_max_edits");
        assertThat(stored("value", "limits.duplicate_name_max_edits")).isEqualTo("2");
        assertThat(save(admin, change("limits.duplicate_name_max_edits", "1")).statusCode()).isEqualTo(200);
    }

    private static void refused(HttpResponse<String> response, String field) {
        assertThat(response.statusCode()).isEqualTo(400);
        JsonNode errors = json(response).get("fieldErrors");
        assertThat(errors).hasSize(1);
        assertThat(errors.get(0).get("field").asString()).isEqualTo(field);
        assertThat(errors.get(0).get("messageKey").asString()).isEqualTo("validation.DuplicateThreshold");
    }

    private List<DuplicateMatch> match(PatientProfile subject, String pid) {
        return duplicates.preview(subject).stream().filter(m -> m.pid().equals(pid)).toList();
    }

    /** A name unlike any other, so that only the date of birth matches. */
    private static String letters() {
        return "N" + UUID.randomUUID().toString().replaceAll("[^a-f]", "");
    }
}
