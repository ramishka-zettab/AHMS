package com.zettab.ahms.patient;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.refdata.NewRefItem;
import com.zettab.ahms.refdata.RefLabels;
import com.zettab.ahms.refdata.ReferenceDataService;
import com.zettab.ahms.support.PostgresIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * AHMS-49: online registration, full and quick, through the real HTTP stack. Data is synthetic: names are random
 * letters, mobiles random digits, and the reference codes are made up here (the city, allergy type and severity
 * lists are empty in the seed).
 */
class PatientRegistrationIT extends PostgresIntegrationTest {

    private static final String REC = "patient.create:F";
    private static final String NURSE = "patient.view:F,consultation.view:L,bed.allocate:F,nursing.note:F,"
        + "vitals.record:F,mar.administer:F,dayprint.print:F";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final ZoneId COLOMBO = ZoneId.of("Asia/Colombo");

    private static String city;
    private static String allergyType;
    private static String severity;

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ReferenceDataService refData;

    String user;

    @BeforeEach
    void setUp() {
        user = String.valueOf(jdbc.queryForObject(
            "INSERT INTO core.app_user (username, display_name) VALUES (?, 'Registration test') RETURNING id",
            Long.class, "reg-" + UUID.randomUUID()));
        if (city == null) {
            city = addItem("city");
            allergyType = addItem("allergy_type");
            severity = addItem("allergy_severity");
        }
    }

    private String addItem(String list) {
        String code = "Z" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
        refData.addItem(list, new NewRefItem(code, new RefLabels("Test item", null, null), null), "it", null);
        return code;
    }

    private static String letters() {
        StringBuilder name = new StringBuilder("Zq");
        for (int i = 0; i < 12; i++) {
            name.append((char) ('a' + ThreadLocalRandom.current().nextInt(26)));
        }
        return name.toString();
    }

    private static String mobile() {
        return "07" + String.format("%08d", ThreadLocalRandom.current().nextLong(100_000_000L));
    }

    private static LocalDate uniqueDob() {
        // Inside the validator's 150-year bound, and away from today so no guardian is needed.
        return LocalDate.of(1890, 1, 1).plusDays(ThreadLocalRandom.current().nextInt(0, 40_000));
    }

    private Map<String, Object> full(String firstName, LocalDate dob) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("titleCode", "MR");
        body.put("firstName", firstName);
        body.put("lastName", letters());
        body.put("sexCode", "MALE");
        body.put("dateOfBirth", dob.toString());
        body.put("language", "EN");
        body.put("patientType", "PAYING");
        body.put("mobile", mobile());
        body.put("address", "1 Test Road");
        body.put("cityCode", city);
        body.put("emergencyContact", Map.of("name", "Contact", "relationshipCode", "SPOUSE", "phone", mobile()));
        body.put("allergyStatus", "RECORDED");
        body.put("allergies", List.of(Map.of("substance", "Substance", "allergyTypeCode", allergyType,
            "severityCode", severity, "reaction", "Rash")));
        body.put("privacyNotice", Map.of("signed", true, "signedBy", "PATIENT"));
        return body;
    }

    private Map<String, Object> quickBody(String firstName) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("firstName", firstName);
        body.put("sexCode", "MALE");
        body.put("ageYears", 30);
        body.put("mobile", mobile());
        body.put("language", "EN");
        body.put("patientType", "NON_PAYING");
        body.put("privacyNotice", Map.of("signed", true, "signedBy", "PATIENT"));
        return body;
    }

    private HttpResponse<String> post(String path, Object body, String asUser, String grants) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        if (asUser != null) {
            request.header("X-Test-User", asUser).header("X-Test-Grants", grants);
        }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode created(HttpResponse<String> response) throws Exception {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return JSON.readTree(response.body());
    }

    private int patientsNamed(String firstName) {
        return jdbc.queryForObject("SELECT count(*) FROM patient.patient WHERE first_name = ?", Integer.class,
            firstName);
    }

    private long patientNumberSequence() {
        return jdbc.queryForObject("SELECT last_value FROM core.number_sequence WHERE doc_type = 'PATIENT'",
            Long.class);
    }

    @Test
    void fullRegistrationReturns201WithAPid() throws Exception {
        JsonNode result = created(post("/api/v1/patients", full(letters(), uniqueDob()), user, REC));

        long id = result.get("id").asLong();
        assertThat(result.get("pid").asString()).matches("^PID\\d{6,}$");
        assertThat(jdbc.queryForObject("SELECT pid FROM patient.patient WHERE id = ?", String.class, id))
            .isEqualTo(result.get("pid").asString());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM patient.patient_contact WHERE patient_id = ?",
            Integer.class, id)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM patient.emergency_contact WHERE patient_id = ?",
            Integer.class, id)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT recorded_by FROM patient.allergy WHERE patient_id = ?", Long.class,
            id)).isEqualTo(Long.parseLong(user));
        assertThat(jdbc.queryForMap("SELECT consent_type, signed_by FROM patient.consent WHERE patient_id = ?", id))
            .containsEntry("consent_type", "PDPA").containsEntry("signed_by", "PATIENT");
        assertThat(jdbc.queryForMap("SELECT quick_registered, allergy_status FROM patient.patient WHERE id = ?", id))
            .containsEntry("quick_registered", false).containsEntry("allergy_status", "RECORDED");
        assertThat(result.get("quickRegistered").asBoolean()).isFalse();
    }

    @Test
    void twoRegistrationsGetDifferentPids() throws Exception {
        String first = created(post("/api/v1/patients", full(letters(), uniqueDob()), user, REC)).get("pid")
            .asString();
        String second = created(post("/api/v1/patients", full(letters(), uniqueDob()), user, REC)).get("pid")
            .asString();

        assertThat(first).isNotEqualTo(second);
    }

    @Test
    void ageGivesAnEstimatedDateOfBirth() throws Exception {
        Map<String, Object> body = full(letters(), uniqueDob());
        body.remove("dateOfBirth");
        body.put("ageYears", 40);

        long id = created(post("/api/v1/patients", body, user, REC)).get("id").asLong();

        assertThat(jdbc.queryForObject("SELECT dob_estimated FROM patient.patient WHERE id = ?", Boolean.class, id))
            .isTrue();
        assertThat(jdbc.queryForObject("SELECT date_of_birth FROM patient.patient WHERE id = ?",
            java.sql.Date.class, id).toLocalDate()).isEqualTo(LocalDate.now(COLOMBO).minusYears(40));
    }

    @Test
    void quickRegistrationStoresNotRecordedAllergyStatus() throws Exception {
        JsonNode result = created(post("/api/v1/patients/quick", quickBody(letters()), user, REC));

        long id = result.get("id").asLong();
        assertThat(result.get("quickRegistered").asBoolean()).isTrue();
        assertThat(jdbc.queryForMap("SELECT quick_registered, allergy_status FROM patient.patient WHERE id = ?", id))
            .containsEntry("quick_registered", true).containsEntry("allergy_status", "NOT_RECORDED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM patient.emergency_contact WHERE patient_id = ?",
            Integer.class, id)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM patient.consent WHERE patient_id = ? "
            + "AND consent_type = 'PDPA'", Integer.class, id)).isEqualTo(1);
    }

    @Test
    void anInvalidRequestWritesNothing() throws Exception {
        String name = letters();
        Map<String, Object> body = full(name, uniqueDob());
        String badMobile = "071234567";
        body.put("mobile", badMobile);
        long sequenceBefore = patientNumberSequence();

        HttpResponse<String> response = post("/api/v1/patients", body, user, REC);

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("\"code\":\"VALIDATION_FAILED\"")
            .contains("\"field\":\"mobile\"").contains("\"messageKey\":\"validation.PhoneDigits\"")
            .doesNotContain(badMobile);
        assertThat(patientsNamed(name)).isZero();
        assertThat(patientNumberSequence()).isEqualTo(sequenceBefore);
    }

    @Test
    void missingEmergencyContactAndUnknownCityAre400() throws Exception {
        Map<String, Object> body = full(letters(), uniqueDob());
        body.remove("emergencyContact");
        body.put("cityCode", "NOPE");

        HttpResponse<String> response = post("/api/v1/patients", body, user, REC);

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("\"field\":\"emergencyContact\"").contains("\"field\":\"cityCode\"");
    }

    @Test
    void minorWithoutGuardianIs400() throws Exception {
        Map<String, Object> body = full(letters(), LocalDate.now(COLOMBO).minusYears(5));

        HttpResponse<String> response = post("/api/v1/patients", body, user, REC);

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("validation.GuardianRequired");
    }

    @Test
    void thePhoneDigitCountComesFromTheSetting() throws Exception {
        Map<String, Object> body = full(letters(), uniqueDob());
        body.put("mobile", "071234567");
        Map<String, Object> contact = new LinkedHashMap<>(Map.of("name", "Contact", "relationshipCode", "SPOUSE"));
        contact.put("phone", "071234568");
        body.put("emergencyContact", contact);
        jdbc.update("UPDATE patient.registration_rule SET value = 9 WHERE rule_key = 'PHONE_DIGITS'");
        try {
            assertThat(post("/api/v1/patients", body, user, REC).statusCode()).isEqualTo(201);
        } finally {
            jdbc.update("UPDATE patient.registration_rule SET value = 10 WHERE rule_key = 'PHONE_DIGITS'");
        }
    }

    @Test
    void registrationIsAuditedWithReferencesOnly() throws Exception {
        String name = letters();
        Map<String, Object> body = full(name, uniqueDob());
        JsonNode result = created(post("/api/v1/patients", body, user, REC));
        String id = String.valueOf(result.get("id").asLong());

        Map<String, Object> row = jdbc.queryForMap("SELECT user_id, details->>'pid' AS pid, "
            + "details->>'quick' AS quick, details->>'offline' AS offline, details::text AS details "
            + "FROM audit.audit_event WHERE action = 'PATIENT_REGISTERED' AND entity_id = ?", id);
        assertThat(row).containsEntry("user_id", user).containsEntry("pid", result.get("pid").asString())
            .containsEntry("quick", "false").containsEntry("offline", "false");
        String details = (String) row.get("details");
        assertThat(details).doesNotContain(name).doesNotContain((String) body.get("mobile"))
            .doesNotContain("1 Test Road");
    }

    @Test
    void notSignedInIs401() throws Exception {
        assertThat(post("/api/v1/patients", full(letters(), uniqueDob()), null, null).statusCode()).isEqualTo(401);
        assertThat(post("/api/v1/patients/quick", quickBody(letters()), null, null).statusCode()).isEqualTo(401);
    }

    @Test
    void nurseIsRefused() throws Exception {
        String nurse = "nurse-" + UUID.randomUUID();
        String name = letters();

        HttpResponse<String> full = post("/api/v1/patients", full(name, uniqueDob()), nurse, NURSE);
        HttpResponse<String> quick = post("/api/v1/patients/quick", quickBody(name), nurse, NURSE);

        assertThat(full.statusCode()).isEqualTo(403);
        assertThat(full.body()).contains("\"code\":\"FORBIDDEN\"");
        assertThat(quick.statusCode()).isEqualTo(403);
        assertThat(quick.body()).contains("\"code\":\"FORBIDDEN\"");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit.audit_event WHERE action = 'ACCESS_REFUSED' "
            + "AND user_id = ?", Integer.class, nurse)).isEqualTo(2);
        assertThat(patientsNamed(name)).isZero();
    }

    @Test
    void aSecondPatientWithTheSameNameAndDobIsFlagged() throws Exception {
        String name = letters();
        LocalDate dob = uniqueDob();
        Map<String, Object> first = full(name, dob);
        Map<String, Object> second = new LinkedHashMap<>(first);
        second.put("mobile", mobile());

        long a = created(post("/api/v1/patients", first, user, REC)).get("id").asLong();
        long b = created(post("/api/v1/patients", second, user, REC)).get("id").asLong();

        assertThat(jdbc.queryForObject("SELECT count(*) FROM patient.duplicate_flag "
            + "WHERE least(patient_id, candidate_patient_id) = ? AND greatest(patient_id, candidate_patient_id) = ?",
            Integer.class, Math.min(a, b), Math.max(a, b))).isEqualTo(1);
    }
}
