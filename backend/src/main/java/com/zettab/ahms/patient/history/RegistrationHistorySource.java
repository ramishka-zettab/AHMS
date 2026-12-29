package com.zettab.ahms.patient.history;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * When and how the patient was registered. Demographics are on the profile, not repeated here. The time is when the
 * privacy notice was signed: for an offline registration the patient row is only written at upload.
 */
@Component
class RegistrationHistorySource implements PatientHistorySource {

    private final JdbcTemplate jdbc;

    RegistrationHistorySource(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Set<HistoryEventType> types() {
        return Set.of(HistoryEventType.REGISTRATION);
    }

    @Override
    public List<HistoryEvent> events(long patientId) {
        return jdbc.query("SELECT p.id, p.pid, p.quick_registered, p.referred_by_code, coalesce((SELECT "
            + "min(c.signed_at) FROM patient.consent c WHERE c.patient_id = p.id AND c.consent_type = 'PDPA'), "
            + "p.created_at) AS registered_at FROM patient.patient p WHERE p.id = ?", (rs, i) -> {
                Map<String, String> details = new HashMap<>();
                details.put("quickRegistered", String.valueOf(rs.getBoolean("quick_registered")));
                details.put("referredByCode", rs.getString("referred_by_code"));
                return new HistoryEvent(HistoryEventType.REGISTRATION, rs.getTimestamp("registered_at").toInstant(),
                    rs.getString("pid"), rs.getLong("id"), details);
            }, patientId);
    }
}
