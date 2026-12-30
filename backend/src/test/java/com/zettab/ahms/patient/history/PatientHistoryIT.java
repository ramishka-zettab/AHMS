package com.zettab.ahms.patient.history;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.support.PostgresIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** AHMS-112: the view-only clinical history, who may read it, and how other modules add to it. */
@Import(PatientHistoryIT.LaterModule.class)
class PatientHistoryIT extends PostgresIntegrationTest {

    private static final String DOCTOR = "patient.view:F,consultation.view:F";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Map<Long, HistoryEvent> PRESCRIPTIONS = new ConcurrentHashMap<>();

    /** Stands for the pharmacy module: a source added without changing the history code. */
    @TestConfiguration
    static class LaterModule {
        @Bean
        PatientHistorySource prescriptions() {
            return new PatientHistorySource() {
                @Override
                public Set<HistoryEventType> types() {
                    return Set.of(HistoryEventType.PRESCRIPTION);
                }

                @Override
                public List<HistoryEvent> events(long patientId) {
                    HistoryEvent event = PRESCRIPTIONS.get(patientId);
                    return event == null ? List.of() : List.of(event);
                }
            };
        }
    }

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    private String user;
    private long id;
    private String pid;
    private String visitNo;

    @BeforeEach
    void setUp() {
        user = String.valueOf(newUser());
        pid = "H-" + UUID.randomUUID().toString().substring(0, 12);
        id = jdbc.queryForObject("INSERT INTO patient.patient (pid, first_name, sex_code, date_of_birth, "
            + "preferred_language, patient_type_default, quick_registered, created_at) VALUES (?, 'History', 'F', "
            + "DATE '1980-02-03', 'EN', 'PAYING', true, TIMESTAMPTZ '2026-01-01 04:00Z') RETURNING id",
            Long.class, pid);
        long doctor = jdbc.queryForObject("INSERT INTO opd.doctor_profile (user_id, registration_number) "
            + "VALUES (?, 'IT-REG') RETURNING id", Long.class, newUser());
        visitNo = "HV-" + UUID.randomUUID().toString().substring(0, 12);
        jdbc.update("INSERT INTO opd.visit (visit_no, patient_id, doctor_id, visit_date, visit_type, status, source, "
            + "consultation_amount, completed_at, created_by, created_at) VALUES (?, ?, ?, DATE '2026-02-01', "
            + "'PAYING', 'BILLED', 'WALK_IN', 1500.00, TIMESTAMPTZ '2026-02-01 05:00Z', 'it', "
            + "TIMESTAMPTZ '2026-02-01 04:00Z')", visitNo, id, doctor);
        jdbc.update("INSERT INTO patient.allergy (patient_id, substance, reaction, recorded_by, recorded_at) "
            + "VALUES (?, 'Yashtimadhu', 'rash', ?, TIMESTAMPTZ '2026-03-01 04:00Z')", id, Long.parseLong(user));
    }

    private long newUser() {
        return jdbc.queryForObject("INSERT INTO core.app_user (username, display_name) VALUES (?, 'History test') "
            + "RETURNING id", Long.class, "hist-" + UUID.randomUUID());
    }

    private HttpResponse<String> get(String path, String grants) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(
            URI.create("http://localhost:" + port + "/api/v1/patients/" + path));
        if (grants != null) {
            b.header("X-Test-User", user).header("X-Test-Grants", grants);
        }
        return HttpClient.newHttpClient().send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode history(String query) throws Exception {
        HttpResponse<String> response = get(id + "/history" + query, DOCTOR);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    private static List<String> types(JsonNode page) {
        List<String> types = new ArrayList<>();
        page.get("items").forEach(item -> types.add(item.get("type").asString()));
        return types;
    }

    private List<String> views(long patientId) {
        return jdbc.queryForList("SELECT details::text FROM audit.audit_event WHERE entity = 'patient' "
            + "AND entity_id = ? AND action = 'PATIENT_RECORD_VIEWED' ORDER BY id", String.class,
            String.valueOf(patientId));
    }

    @Test
    void theTimelineIsNewestFirstAcrossSources() throws Exception {
        PRESCRIPTIONS.put(id, new HistoryEvent(HistoryEventType.PRESCRIPTION, Instant.parse("2026-02-01T06:00:00Z"),
            "P-0412", 7, Map.of("paperNumber", "P-0412")));

        JsonNode page = history("");

        assertThat(types(page)).containsExactly("ALLERGY", "PRESCRIPTION", "VISIT", "REGISTRATION");
        assertThat(page.get("totalItems").asInt()).isEqualTo(4);
        JsonNode allergy = page.get("items").get(0);
        assertThat(allergy.get("occurredAt").asString()).isEqualTo("2026-03-01T04:00:00Z");
        assertThat(allergy.get("details").get("substance").asString()).isEqualTo("Yashtimadhu");
        assertThat(allergy.get("details").get("reaction").asString()).isEqualTo("rash");
        assertThat(allergy.get("details").get("state").asString()).isEqualTo("ACTIVE");
        assertThat(allergy.get("details").has("severityCode")).isFalse();
        assertThat(page.get("items").get(1).get("details").get("paperNumber").asString()).isEqualTo("P-0412");
        JsonNode visit = page.get("items").get(2);
        assertThat(visit.get("reference").asString()).isEqualTo(visitNo);
        assertThat(visit.get("details").get("visitType").asString()).isEqualTo("PAYING");
        assertThat(visit.get("details").get("doctorName").asString()).isEqualTo("History test");
        JsonNode registration = page.get("items").get(3);
        assertThat(registration.get("reference").asString()).isEqualTo(pid);
        assertThat(registration.get("details").get("quickRegistered").asString()).isEqualTo("true");
    }

    /** A patient registered offline: the row is written at upload, the privacy notice keeps the real time. */
    @Test
    void anOfflineRegistrationIsDatedWhenItHappenedNotWhenItWasUploaded() throws Exception {
        jdbc.update("INSERT INTO patient.consent (patient_id, consent_type, signed_by, signed_at) "
            + "VALUES (?, 'PDPA', 'PATIENT', TIMESTAMPTZ '2025-12-30 04:00Z')", id);

        JsonNode registration = history("?type=REGISTRATION").get("items").get(0);

        assertThat(registration.get("occurredAt").asString()).isEqualTo("2025-12-30T04:00:00Z");
    }

    @Test
    void correctedAllergiesStayInTheHistoryWithTheirState() throws Exception {
        for (String state : List.of("INACTIVE", "ENTERED_IN_ERROR")) {
            jdbc.update("INSERT INTO patient.allergy (patient_id, substance, state, recorded_by) VALUES (?, ?, ?, ?)",
                id, "Sample", state, Long.parseLong(user));
        }
        List<String> states = new ArrayList<>();

        history("?type=ALLERGY").get("items")
            .forEach(item -> states.add(item.get("details").get("state").asString()));

        assertThat(states).containsExactlyInAnyOrder("ACTIVE", "INACTIVE", "ENTERED_IN_ERROR");
    }

    private List<String> refusals() {
        return jdbc.queryForList("SELECT concat(details->>'reason', ' ', details->>'permission') "
            + "FROM audit.audit_event WHERE action = 'ACCESS_REFUSED' AND user_id = ? ORDER BY id", String.class,
            user);
    }

    @Test
    void aVisitShowsNoMoneyAndNoBillingState() throws Exception {
        HttpResponse<String> response = get(id + "/history?type=VISIT", DOCTOR);

        assertThat(response.body()).doesNotContain("1500").doesNotContainIgnoringCase("amount")
            .doesNotContain("BILLED");
        assertThat(JSON.readTree(response.body()).get("items").get(0).get("details").get("status").asString())
            .isEqualTo("COMPLETED");
    }

    @Test
    void filtersByOneOrMoreEventTypesAndPages() throws Exception {
        assertThat(types(history("?type=VISIT"))).containsExactly("VISIT");
        assertThat(types(history("?type=VISIT&type=ALLERGY"))).containsExactly("ALLERGY", "VISIT");
        // Declared for a later module, nothing to show yet.
        assertThat(history("?type=ADMISSION").get("totalItems").asInt()).isZero();

        JsonNode second = history("?size=2&page=1");
        assertThat(types(second)).containsExactly("REGISTRATION");
        assertThat(second.get("totalItems").asInt()).isEqualTo(3);
        assertThat(second.get("totalPages").asInt()).isEqualTo(2);
        assertThat(types(history("?page=2147483647&size=100"))).isEmpty();
    }

    @Test
    void anUnknownTypeOrBadPageIsRefused() throws Exception {
        assertThat(get(id + "/history?type=PAYMENT", DOCTOR).statusCode()).isEqualTo(400);
        assertThat(get(id + "/history?page=-1", DOCTOR).statusCode()).isEqualTo(400);
        assertThat(get(id + "/history?size=0", DOCTOR).statusCode()).isEqualTo(400);
        assertThat(views(id)).isEmpty();
    }

    @Test
    void anUnknownPatientIsNotFoundAndNothingIsAuditedAsViewed() throws Exception {
        assertThat(get("999999999/history", DOCTOR).statusCode()).isEqualTo(404);
        assertThat(views(999999999L)).isEmpty();
    }

    @Test
    void everyViewIsAuditedWithoutClinicalOrPersonalData() throws Exception {
        history("");
        history("?type=VISIT&type=ALLERGY");

        List<String> views = views(id);
        assertThat(views).hasSize(2);
        assertThat(views.get(0)).contains("history").doesNotContain("Yashtimadhu").doesNotContain(pid);
        assertThat(views.get(1)).contains("ALLERGY,VISIT");
    }

    @Test
    void aCallerWithoutBothFullGrantsSeesNothing() throws Exception {
        List<String> refused = List.of(
            // Reception: demographics, appointments and visits, but no clinical data.
            "patient.view:F,patient.create:F,appointment.manage:F",
            "patient.view:F,consultation.view:L",
            "patient.view:L,consultation.view:F",
            "consultation.view:F");
        for (String grants : refused) {
            HttpResponse<String> response = get(id + "/history", grants);
            assertThat(response.statusCode()).as(grants).isEqualTo(403);
            assertThat(response.body()).doesNotContain("Yashtimadhu");
        }
        assertThat(get(id + "/history", null).statusCode()).isEqualTo(401);
        assertThat(views(id)).isEmpty();
        // A key not held at all is a missing permission; a key held only as limited is outside the scope.
        assertThat(refusals()).containsExactly("MISSING_PERMISSION consultation.view", "OUTSIDE_SCOPE ",
            "OUTSIDE_SCOPE ", "MISSING_PERMISSION patient.view");
    }

    @Test
    void ofTheDefaultRolesOnlyTheDoctorReadsTheHistory() throws Exception {
        Map<String, String> roles = new java.util.TreeMap<>();
        jdbc.query("SELECT r.code, string_agg(p.key || CASE WHEN rp.limited THEN ':L' ELSE ':F' END, ',') AS grants "
            + "FROM core.role r JOIN core.role_permission rp ON rp.role_id = r.id "
            + "JOIN core.permission p ON p.id = rp.permission_id WHERE r.code IN ('ADMIN', 'RECEPTION', 'DOCTOR', "
            + "'NURSE', 'THERAPIST', 'PHARMACIST', 'CASHIER', 'STORE1_KEEPER', 'STORE2_KEEPER') GROUP BY r.code",
            rs -> {
                roles.put(rs.getString("code"), rs.getString("grants"));
            });

        assertThat(roles).hasSize(9);
        for (var role : roles.entrySet()) {
            assertThat(get(id + "/history", role.getValue()).statusCode()).as(role.getKey())
                .isEqualTo(role.getKey().equals("DOCTOR") ? 200 : 403);
        }
    }
}
