package com.zettab.ahms.patient.history;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Every allergy ever recorded, including inactive and entered-in-error ones, each with its state. */
@Component
class AllergyHistorySource implements PatientHistorySource {

    private final JdbcTemplate jdbc;

    AllergyHistorySource(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Set<HistoryEventType> types() {
        return Set.of(HistoryEventType.ALLERGY);
    }

    @Override
    public List<HistoryEvent> events(long patientId) {
        return jdbc.query("SELECT id, substance, allergy_type_code, severity_code, reaction, state, recorded_at "
            + "FROM patient.allergy WHERE patient_id = ?", (rs, i) -> {
                Map<String, String> details = new HashMap<>();
                details.put("substance", rs.getString("substance"));
                details.put("allergyTypeCode", rs.getString("allergy_type_code"));
                details.put("severityCode", rs.getString("severity_code"));
                details.put("reaction", rs.getString("reaction"));
                details.put("state", rs.getString("state"));
                return new HistoryEvent(HistoryEventType.ALLERGY, rs.getTimestamp("recorded_at").toInstant(), null,
                    rs.getLong("id"), details);
            }, patientId);
    }
}
