package com.zettab.ahms.patient;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.support.PostgresIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** AHMS-52: likely duplicates of a patient who is not saved yet. Read-only, needs patient.create and full patient.view. */
class PatientDuplicatePreviewIT extends PostgresIntegrationTest {

    private static final String PATH = "/api/v1/patients/duplicates/preview";
    private static final String GRANTS = "patient.create:F,patient.view:F";

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    private HttpResponse<String> preview(String grants, String body) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + PATH))
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .header("X-Test-User", "reception-1").header("X-Test-Grants", grants)
            .header("Content-Type", "application/json").build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static JsonNode json(HttpResponse<String> response) {
        return JsonMapper.builder().build().readTree(response.body());
    }

    /** Letters only and long, so no other test's name is within the "similar name" distance. */
    private static String uniqueName() {
        return UUID.randomUUID().toString().replace("-", "").chars()
            .map(c -> 'a' + Character.digit(c, 16)).limit(16)
            .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString();
    }

    /** A date of birth no other patient in the database has, because a shared date alone is a match. */
    private LocalDate unusedDob() {
        LocalDate dob = LocalDate.of(1900, 1, 1);
        while (jdbc.queryForObject("SELECT count(*) FROM patient.patient WHERE date_of_birth = ?", Integer.class,
                java.sql.Date.valueOf(dob)) > 0) {
            dob = dob.plusDays(1);
        }
        return dob;
    }

    private String savedPatient(LocalDate dob) {
        String name = uniqueName();
        jdbc.update("INSERT INTO patient.patient (pid, first_name, last_name, sex_code, date_of_birth, "
            + "preferred_language, patient_type_default, allergy_status) "
            + "VALUES (?, ?, ?, 'F', ?, 'EN', 'PAYING', 'NONE_KNOWN')",
            "T-" + UUID.randomUUID().toString().substring(0, 12), name, uniqueName(), java.sql.Date.valueOf(dob));
        return name;
    }

    private String lastNameOf(String first) {
        return jdbc.queryForObject("SELECT last_name FROM patient.patient WHERE first_name = ?", String.class, first);
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }

    @Test
    void showsALikelyMatchWithItsPidScoreAndReasonsAndWritesNothing() throws Exception {
        LocalDate dob = unusedDob();
        String first = savedPatient(dob);
        int flags = count("patient.duplicate_flag");
        int audits = count("audit.audit_event");

        HttpResponse<String> response = preview(GRANTS,
            "{\"firstName\":\"" + first + "\",\"lastName\":\"" + lastNameOf(first) + "\",\"dateOfBirth\":\"" + dob + "\"}");

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode matches = json(response);
        assertThat(matches.size()).isEqualTo(1);
        assertThat(matches.get(0).get("firstName").asString()).isEqualTo(first);
        assertThat(matches.get(0).get("pid").asString()).startsWith("T-");
        assertThat(matches.get(0).get("score").asInt()).isPositive();
        assertThat(matches.get(0).get("reasons").toString()).contains("SAME_NAME", "SAME_DOB");
        assertThat(matches.get(0).has("nic")).isFalse();
        assertThat(count("patient.duplicate_flag")).isEqualTo(flags);
        assertThat(count("audit.audit_event")).isEqualTo(audits);
    }

    @Test
    void anAgeStandsForADateOfBirthAsInRegistration() throws Exception {
        LocalDate dob = LocalDate.now(java.time.ZoneId.of("Asia/Colombo")).minusYears(44);
        String first = savedPatient(dob);

        HttpResponse<String> response = preview(GRANTS,
            "{\"firstName\":\"" + first + "\",\"lastName\":\"" + lastNameOf(first) + "\",\"ageYears\":44}");

        assertThat(json(response).get(0).get("reasons").toString()).contains("SAME_DOB");
    }

    @Test
    void anEmptyFormAndAnUnrelatedNameShowNothing() throws Exception {
        assertThat(json(preview(GRANTS, "{}")).size()).isZero();
        assertThat(json(preview(GRANTS, "{\"firstName\":\"" + uniqueName() + "\"}")).size()).isZero();
    }

    @Test
    void needsPatientCreate() throws Exception {
        assertThat(preview("patient.view:F", "{}").statusCode()).isEqualTo(403);
    }

    /** AHMS-253: the answer names other patients, so it needs what search and profile need. */
    @Test
    void needsPatientViewAsWell() throws Exception {
        assertThat(preview("patient.create:F", "{}").statusCode()).isEqualTo(403);
    }

    @Test
    void refusesALimitedPatientView() throws Exception {
        assertThat(preview("patient.create:F,patient.view:L", "{}").statusCode()).isEqualTo(403);
    }

    @Test
    void refusesInputItCannotSafelyUse() throws Exception {
        assertThat(preview(GRANTS, "{\"firstName\":\"" + "a".repeat(201) + "\"}").statusCode())
            .isEqualTo(400);
        assertThat(preview(GRANTS, "{\"nic\":\"a\\u0000b\"}").statusCode()).isEqualTo(400);
        assertThat(preview(GRANTS, "{\"ageYears\":-1}").statusCode()).isEqualTo(400);
        assertThat(preview(GRANTS, "{\"dateOfBirth\":\"+999999999-01-01\"}").statusCode())
            .isEqualTo(200);
    }
}
