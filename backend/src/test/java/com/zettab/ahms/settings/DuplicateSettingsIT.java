package com.zettab.ahms.settings;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.patient.duplicate.DuplicateCheckService;
import com.zettab.ahms.patient.duplicate.DuplicateMatch;
import com.zettab.ahms.patient.duplicate.PatientProfile;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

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

    private List<DuplicateMatch> match(PatientProfile subject, String pid) {
        return duplicates.preview(subject).stream().filter(m -> m.pid().equals(pid)).toList();
    }

    /** A name unlike any other, so that only the date of birth matches. */
    private static String letters() {
        return "N" + UUID.randomUUID().toString().replaceAll("[^a-f]", "");
    }
}
