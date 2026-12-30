package com.zettab.ahms.patient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zettab.ahms.support.PostgresIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** AHMS-68: who signed which version of the privacy notice, and the separate photo and research consents. */
class PrivacyConsentIT extends PostgresIntegrationTest {

    private static final String REC = "patient.create:F";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    String user;

    @BeforeEach
    void setUp() {
        user = String.valueOf(jdbc.queryForObject(
            "INSERT INTO core.app_user (username, display_name) VALUES (?, 'Consent test') RETURNING id",
            Long.class, "consent-" + UUID.randomUUID()));
    }

    private static Map<String, Object> quick(Map<String, Object> notice) {
        StringBuilder name = new StringBuilder("Zc");
        for (int i = 0; i < 12; i++) {
            name.append((char) ('a' + ThreadLocalRandom.current().nextInt(26)));
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("firstName", name.toString());
        body.put("sexCode", "FEMALE");
        body.put("ageYears", 30);
        body.put("mobile", "07" + String.format("%08d", ThreadLocalRandom.current().nextLong(100_000_000L)));
        body.put("language", "EN");
        body.put("patientType", "PAYING");
        body.put("privacyNotice", notice);
        return body;
    }

    private static Map<String, Object> signedByPatient() {
        return new LinkedHashMap<>(Map.of("signed", true, "signedBy", "PATIENT"));
    }

    private HttpResponse<String> send(String path, Object body, String grants) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Content-Type", "application/json").header("X-Test-User", user).header("X-Test-Grants", grants);
        if (body != null) {
            request.POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private long registered(Map<String, Object> notice) throws Exception {
        HttpResponse<String> response = send("/api/v1/patients/quick", quick(notice), REC);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return JSON.readTree(response.body()).get("id").asLong();
    }

    private List<Map<String, Object>> consents(long patient) {
        return jdbc.queryForList("SELECT consent_type, signed_by, guardian_name, guardian_relationship_code, "
            + "recorded_by, notice_version FROM patient.consent WHERE patient_id = ? ORDER BY consent_type", patient);
    }

    private int currentVersion() {
        return jdbc.queryForObject("SELECT max(version) FROM patient.privacy_notice", Integer.class);
    }

    @Test
    void theNoticeSignedByThePatientIsStoredWithItsVersionAndTheStaffMember() throws Exception {
        List<Map<String, Object>> rows = consents(registered(signedByPatient()));

        assertThat(rows).hasSize(1);
        assertThat(rows.get(0)).containsEntry("consent_type", "PDPA").containsEntry("signed_by", "PATIENT")
            .containsEntry("notice_version", currentVersion()).containsEntry("recorded_by", Long.parseLong(user))
            .containsEntry("guardian_relationship_code", null);
    }

    @Test
    void photoAndResearchConsentAreRowsOfTheirOwnSignedByTheSameGuardian() throws Exception {
        Map<String, Object> notice = new LinkedHashMap<>(Map.of("signed", true, "signedBy", "GUARDIAN",
            "guardianName", "Guardian Name", "guardianRelationshipCode", "MOTHER", "photoConsent", true,
            "researchConsent", true));

        List<Map<String, Object>> rows = consents(registered(notice));

        assertThat(rows).extracting(r -> r.get("consent_type")).containsExactly("PDPA", "PHOTO", "RESEARCH");
        assertThat(rows).allSatisfy(r -> assertThat(r).containsEntry("signed_by", "GUARDIAN")
            .containsEntry("guardian_name", "Guardian Name").containsEntry("guardian_relationship_code", "MOTHER")
            .containsEntry("recorded_by", Long.parseLong(user)).containsEntry("notice_version", currentVersion()));
    }

    @Test
    void consentNotGivenIsNotRecorded() throws Exception {
        Map<String, Object> notice = signedByPatient();
        notice.put("photoConsent", false);

        assertThat(consents(registered(notice))).extracting(r -> r.get("consent_type")).containsExactly("PDPA");
    }

    @Test
    void theVersionTheScreenShowedIsKeptEvenWhenThereIsANewerOne() throws Exception {
        int shown = currentVersion();
        jdbc.update("INSERT INTO patient.privacy_notice (version, text_en, text_si, text_ta) VALUES (?, 'n', 'n', 'n')",
            shown + 1);
        Map<String, Object> notice = signedByPatient();
        notice.put("noticeVersion", shown);

        assertThat(consents(registered(notice)).get(0)).containsEntry("notice_version", shown);
        assertThat(consents(registered(signedByPatient())).get(0)).containsEntry("notice_version", shown + 1);
    }

    @Test
    void anUnknownVersionOrAGuardianWithoutARelationshipIsRefused() throws Exception {
        Map<String, Object> unknown = signedByPatient();
        unknown.put("noticeVersion", currentVersion() + 100);
        Map<String, Object> noRelationship = new LinkedHashMap<>(
            Map.of("signed", true, "signedBy", "GUARDIAN", "guardianName", "Guardian Name"));

        HttpResponse<String> first = send("/api/v1/patients/quick", quick(unknown), REC);
        HttpResponse<String> second = send("/api/v1/patients/quick", quick(noRelationship), REC);

        assertThat(first.statusCode()).isEqualTo(400);
        assertThat(first.body()).contains("privacyNotice.noticeVersion");
        assertThat(second.statusCode()).isEqualTo(400);
        assertThat(second.body()).contains("privacyNotice.guardianRelationshipCode");
    }

    @Test
    void theCurrentNoticeIsServedInThreeLanguagesToWhoeverMayRegister() throws Exception {
        HttpResponse<String> response = send("/api/v1/patients/privacy-notice", null, REC);

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        JsonNode notice = JSON.readTree(response.body());
        assertThat(notice.get("version").asInt()).isEqualTo(currentVersion());
        assertThat(notice.get("approved").asBoolean()).isFalse();
        for (String language : List.of("en", "si", "ta")) {
            assertThat(notice.get("text").get(language).asString()).isNotBlank();
        }
        assertThat(send("/api/v1/patients/privacy-notice", null, "patient.view:F").statusCode()).isEqualTo(403);
    }

    @Test
    void theWordingOfAVersionCannotBeChangedOrRemoved() {
        assertThatThrownBy(() -> jdbc.update("UPDATE patient.privacy_notice SET text_en = 'x' WHERE version = 1"))
            .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("DELETE FROM patient.privacy_notice WHERE version = 1"))
            .isInstanceOf(DataAccessException.class);
    }
}
