package com.zettab.ahms.patient;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.support.PostgresIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** AHMS-60: search, profile, edit and allergy actions, and who may use them. */
class PatientRecordIT extends PostgresIntegrationTest {

    private static final String BASE = "/api/v1/patients";
    private static final String RECEPTION = "patient.view:F,patient.create:F";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    private String user;
    private String first;
    private String mobile;
    private String nic;
    private long id;
    private String pid;

    @BeforeEach
    void setUp() {
        user = String.valueOf(jdbc.queryForObject(
            "INSERT INTO core.app_user (username, display_name) VALUES (?, 'Record test') RETURNING id",
            Long.class, "rec-" + UUID.randomUUID()));
        first = "Zr" + UUID.randomUUID().toString().replace("-", "").substring(0, 14);
        mobile = "07" + String.format("%08d", ThreadLocalRandom.current().nextLong(100_000_000L));
        nic = String.format("%09d", ThreadLocalRandom.current().nextLong(1_000_000_000L)) + "V";
        pid = "R-" + UUID.randomUUID().toString().substring(0, 12);
        id = jdbc.queryForObject("INSERT INTO patient.patient (pid, first_name, last_name, sex_code, date_of_birth, "
            + "nic, preferred_language, patient_type_default) VALUES (?, ?, 'Sample', 'F', DATE '1980-02-03', ?, "
            + "'EN', 'PAYING') RETURNING id", Long.class, pid, first, nic);
        jdbc.update("INSERT INTO patient.patient_contact (patient_id, mobile, address) VALUES (?, ?, 'Old Road')",
            id, mobile);
    }

    private HttpResponse<String> send(String method, String path, String grants, String body) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + BASE + path))
            .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body))
            .header("X-Test-User", user).header("X-Test-Grants", grants).header("Content-Type", "application/json");
        return HttpClient.newHttpClient().send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode ok(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    private JsonNode search(String body) throws Exception {
        return ok(send("POST", "/search", RECEPTION, body));
    }

    private void assertFindsOnlyThis(String q) throws Exception {
        JsonNode page = search("{\"q\":\"" + q + "\"}");
        assertThat(page.get("totalItems").asInt()).as(q).isEqualTo(1);
        assertThat(page.get("items").get(0).get("pid").asString()).isEqualTo(pid);
    }

    private List<String> audit(String action) {
        return jdbc.queryForList("SELECT details::text FROM audit.audit_event WHERE entity = 'patient' "
            + "AND entity_id = ? AND action = ?", String.class, String.valueOf(id), action);
    }

    private String edit(int version, String mobileValue, String type) {
        return "{\"version\":" + version + ",\"mobile\":\"" + mobileValue + "\",\"address\":\"New Road\","
            + "\"email\":\"a@example.test\",\"patientType\":\"" + type + "\","
            + "\"emergencyContact\":{\"name\":\"Bo\",\"relationshipCode\":\"SPOUSE\",\"phone\":\"0700000001\"}}";
    }

    @Test
    void findsByNamePidPhoneOrNicAndFilters() throws Exception {
        assertFindsOnlyThis(first.toLowerCase());
        assertFindsOnlyThis(first + " Sample");
        assertFindsOnlyThis(pid);
        assertFindsOnlyThis(mobile);
        assertFindsOnlyThis(nic);
        assertThat(search("{\"q\":\"" + first + "\",\"patientType\":\"NON_PAYING\"}").get("totalItems").asInt())
            .isZero();
        assertThat(search("{\"q\":\"" + first + "\",\"status\":\"INACTIVE\"}").get("totalItems").asInt()).isZero();
    }

    @Test
    void wildcardsAreText_andShortNumbersDoNotSearchPhones() throws Exception {
        assertThat(search("{\"q\":\"" + first + "%\"}").get("totalItems").asInt()).isZero();
        String two = mobile.substring(8);
        JsonNode items = search("{\"q\":\"" + two + "\",\"size\":100}").get("items");
        for (JsonNode item : items) {
            // Whatever matched did so on its name or PID, not on two digits of a phone or NIC.
            assertThat((item.get("name").asString() + item.get("pid").asString())).contains(two);
        }
    }

    @Test
    void pagesTheList() throws Exception {
        JsonNode page = search("{\"size\":1}");
        assertThat(page.get("items").size()).isEqualTo(1);
        assertThat(page.get("totalItems").asInt()).isPositive();
    }

    @Test
    void theProfileShowsDemographicsAllergyStatusAndPrivacyFlag() throws Exception {
        JsonNode profile = ok(send("GET", "/" + id, RECEPTION, null));

        assertThat(profile.get("pid").asString()).isEqualTo(pid);
        assertThat(profile.get("allergyStatus").asString()).isEqualTo("NOT_RECORDED");
        assertThat(profile.get("privacyNoticeSigned").asBoolean()).isFalse();
        assertThat(profile.get("mobile").asString()).isEqualTo(mobile);
        assertThat(profile.get("age").asInt()).isPositive();
        assertThat(send("GET", "/999999999", RECEPTION, null).statusCode()).isEqualTo(404);
    }

    @Test
    void viewingAProfileIsAudited() throws Exception {
        ok(send("GET", "/" + id, RECEPTION, null));

        assertThat(audit("PATIENT_RECORD_VIEWED")).singleElement().asString()
            .contains("profile", pid)
            .doesNotContain(first, mobile, nic);
    }

    @Test
    void viewsAtTheSameMomentKeepTheAuditChainLinear() throws Exception {
        Long before = jdbc.queryForObject("SELECT coalesce(max(id), 0) FROM audit.audit_event", Long.class);
        try (ExecutorService pool = Executors.newFixedThreadPool(8)) {
            List<Future<HttpResponse<String>>> views = new ArrayList<>();
            for (int i = 0; i < 40; i++) {
                views.add(pool.submit(() -> send("GET", "/" + id, RECEPTION, null)));
            }
            for (Future<HttpResponse<String>> view : views) {
                ok(view.get());
            }
        }

        assertThat(audit("PATIENT_RECORD_VIEWED")).hasSize(40);
        assertThat(jdbc.queryForList("SELECT prev_hash FROM audit.audit_event WHERE id > ? GROUP BY prev_hash "
            + "HAVING count(*) > 1", String.class, before)).isEmpty();
    }

    @Test
    void refusedUnknownAndEditRequestsRecordNoView() throws Exception {
        assertThat(send("GET", "/" + id, "patient.view:L", null).statusCode()).isEqualTo(403);
        assertThat(send("GET", "/999999999", RECEPTION, null).statusCode()).isEqualTo(404);
        ok(send("PUT", "/" + id, RECEPTION, edit(0, mobile, "PAYING")));

        assertThat(audit("PATIENT_RECORD_VIEWED")).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit.audit_event "
            + "WHERE action = 'PATIENT_RECORD_VIEWED' AND entity_id = '999999999'", Integer.class)).isZero();
    }

    @Test
    void aLimitedViewGrantSeesNoPatient() throws Exception {
        String limited = "patient.view:L,patient.create:F";

        assertThat(send("POST", "/search", limited, "{}").statusCode()).isEqualTo(403);
        assertThat(send("GET", "/" + id, limited, null).statusCode()).isEqualTo(403);
        assertThat(send("PUT", "/" + id, limited, edit(0, mobile, "PAYING")).statusCode()).isEqualTo(403);
        assertThat(send("POST", "/" + id + "/allergies/none-known", limited, null).statusCode()).isEqualTo(403);
        assertThat(send("POST", "/" + id + "/allergies", limited, "{\"substance\":\"x\"}").statusCode())
            .isEqualTo(403);
    }

    @Test
    void changingNeedsPatientCreate() throws Exception {
        assertThat(send("PUT", "/" + id, "patient.view:F", edit(0, mobile, "PAYING")).statusCode()).isEqualTo(403);
        assertThat(send("POST", "/" + id + "/allergies/none-known", "patient.view:F", null).statusCode())
            .isEqualTo(403);
    }

    @Test
    void editsDetailsOnceAndAuditsFieldNamesNotValues() throws Exception {
        String newMobile = "0711111111";

        JsonNode profile = ok(send("PUT", "/" + id, RECEPTION, edit(0, newMobile, "NON_PAYING")));

        assertThat(profile.get("mobile").asString()).isEqualTo(newMobile);
        assertThat(profile.get("patientType").asString()).isEqualTo("NON_PAYING");
        assertThat(profile.get("emergencyContact").get("name").asString()).isEqualTo("Bo");
        assertThat(profile.get("version").asInt()).isEqualTo(1);
        assertThat(audit("PATIENT_UPDATED")).singleElement().asString()
            .contains("mobile", "patientType", pid).doesNotContain(newMobile, "New Road");
        // The second writer still holds version 0.
        assertThat(send("PUT", "/" + id, RECEPTION, edit(0, mobile, "PAYING")).statusCode()).isEqualTo(409);
    }

    @Test
    void refusesInvalidDetails() throws Exception {
        assertThat(send("PUT", "/" + id, RECEPTION, edit(0, "123", "PAYING")).body()).contains("PhoneDigits");
        assertThat(send("PUT", "/" + id, RECEPTION,
            "{\"version\":0,\"mobile\":\"" + mobile + "\",\"patientType\":\"PAYING\"}").body()).contains("address");
    }

    @Test
    void anUnchangedCodeThatIsNoLongerActiveDoesNotBlockAnEdit() throws Exception {
        jdbc.update("UPDATE patient.patient_contact SET city_code = 'RETIRED' WHERE patient_id = ?", id);
        String body = "{\"version\":0,\"mobile\":\"" + mobile + "\",\"cityCode\":\"%s\",\"patientType\":\"PAYING\"}";

        assertThat(send("PUT", "/" + id, RECEPTION, body.formatted("OTHER")).body()).contains("UnknownCode");
        assertThat(ok(send("PUT", "/" + id, RECEPTION, body.formatted("RETIRED"))).get("cityCode").asString())
            .isEqualTo("RETIRED");
    }

    @Test
    void recordsNoKnownAllergiesThenAnAllergy() throws Exception {
        JsonNode none = ok(send("POST", "/" + id + "/allergies/none-known", RECEPTION, null));
        assertThat(none.get("allergyStatus").asString()).isEqualTo("NONE_KNOWN");

        JsonNode recorded = ok(send("POST", "/" + id + "/allergies", RECEPTION,
            "{\"substance\":\"Substance\",\"reaction\":\"Rash\"}"));
        assertThat(recorded.get("allergyStatus").asString()).isEqualTo("RECORDED");
        assertThat(recorded.get("allergies").get(0).get("substance").asString()).isEqualTo("Substance");
        assertThat(audit("ALLERGY_RECORDED")).singleElement().asString().doesNotContain("Substance", "Rash");
        // A recorded allergy is never overwritten by "none known".
        assertThat(send("POST", "/" + id + "/allergies/none-known", RECEPTION, null).statusCode()).isEqualTo(409);
        assertThat(send("POST", "/" + id + "/allergies", RECEPTION, "{\"substance\":\" \"}").statusCode())
            .isEqualTo(400);
    }
}
