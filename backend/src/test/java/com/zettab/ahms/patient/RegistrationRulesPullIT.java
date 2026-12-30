package com.zettab.ahms.patient;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.support.PostgresIntegrationTest;
import com.zettab.ahms.sync.DeviceService;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** AHMS-100: the registration rules a computer keeps, so it does not save offline what the server will refuse. */
class RegistrationRulesPullIT extends PostgresIntegrationTest {

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    DeviceService devices;

    private JsonNode rules(String grants) throws Exception {
        String device = "R" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
        String credential = devices.register(device, "Reception", false, "rules-it").credential();
        long user = jdbc.queryForObject("INSERT INTO core.app_user (username, display_name) VALUES (?, 'Rules test') "
            + "RETURNING id", Long.class, "rules-" + UUID.randomUUID());
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port
                + "/api/v1/sync/changes?deviceId=" + device))
            .header("X-Test-User", String.valueOf(user)).header("X-Test-Grants", grants)
            .header("X-Device-Credential", credential).build();
        HttpResponse<String> response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JsonMapper.builder().build().readTree(response.body()).get("snapshots").get("modules")
            .get("registrationRules");
    }

    private int stored(String key) {
        return jdbc.queryForObject("SELECT value FROM patient.registration_rule WHERE rule_key = ?", Integer.class,
            key);
    }

    @Test
    void whoeverMayRegisterGetsTheRulesAsStored() throws Exception {
        JsonNode rules = rules("patient.create:F");

        assertThat(rules.get("phoneDigits").asInt()).isEqualTo(stored("PHONE_DIGITS"));
        assertThat(rules.get("adultAgeYears").asInt()).isEqualTo(stored("ADULT_AGE_YEARS"));
        // The notice travels with the rules, so that a registration without a connection shows the same wording.
        assertThat(rules.get("notice").get("version").asInt())
            .isEqualTo(jdbc.queryForObject("SELECT max(version) FROM patient.privacy_notice", Integer.class));
        assertThat(rules.get("notice").get("text").get("si").asString()).isNotBlank();
    }

    @Test
    void anyoneElseGetsNothing() throws Exception {
        assertThat(rules("appointment.manage:F").isNull()).isTrue();
    }
}
