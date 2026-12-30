package com.zettab.ahms.opd;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.numbering.NumberSequenceService;
import com.zettab.ahms.support.PostgresIntegrationTest;
import com.zettab.ahms.sync.DeviceService;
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

/** AHMS-100: the doctor data a computer keeps so a walk-in can be taken offline. */
class OpdDoctorsPullIT extends PostgresIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    DeviceService devices;

    private String credential;

    private String device() {
        String device = "D" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
        credential = devices.register(device, "Reception", false, "doctors-it").credential();
        return device;
    }

    private JsonNode pull(String device, String user, String grants, String cursor) throws Exception {
        String since = cursor == null ? "" : "&since=" + cursor;
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port
                + "/api/v1/sync/changes?deviceId=" + device + since))
            .header("X-Test-User", user).header("X-Test-Grants", grants)
            .header("X-Device-Credential", credential)
            .build();
        HttpResponse<String> response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    private JsonNode doctors(String grants) throws Exception {
        JsonNode modules = pull(device(), String.valueOf(OpdFixtures.user(jdbc)), grants, null)
            .get("snapshots").get("modules");
        assertThat(modules.has("opdDoctors")).isTrue();
        return modules.get("opdDoctors");
    }

    private static JsonNode find(JsonNode doctors, long id) {
        for (JsonNode doctor : doctors) {
            if (doctor.get("doctorId").asLong() == id) {
                return doctor;
            }
        }
        return null;
    }

    @Test
    void activeDoctorsComeWithSessionsAndLeaveDatesButNotTheReason() throws Exception {
        LocalDate today = LocalDate.now(NumberSequenceService.HOSPITAL_ZONE);
        long doctor = OpdFixtures.doctor(jdbc, true);
        long inactive = OpdFixtures.doctor(jdbc, false);
        jdbc.update("INSERT INTO opd.schedule (doctor_id, weekday, start_time, end_time) "
            + "VALUES (?, 1, TIME '08:00', TIME '12:00')", doctor);
        jdbc.update("INSERT INTO opd.leave (doctor_id, from_date, to_date, reason) VALUES (?, ?, ?, 'private')",
            doctor, today.plusDays(1), today.plusDays(2));
        jdbc.update("INSERT INTO opd.leave (doctor_id, from_date, to_date, reason) VALUES (?, ?, ?, 'old')",
            doctor, today.minusDays(9), today.minusDays(8));

        JsonNode doctors = doctors("appointment.manage:F").get("doctors");

        JsonNode found = find(doctors, doctor);
        assertThat(find(doctors, inactive)).isNull();
        assertThat(found.get("name").asString()).isEqualTo("Test");
        assertThat(found.get("waiting").asInt()).isZero();
        assertThat(found.get("sessions").toString())
            .isEqualTo("[{\"weekday\":1,\"from\":\"08:00:00\",\"to\":\"12:00:00\"}]");
        assertThat(found.get("leave").toString()).isEqualTo(
            "[{\"from\":\"" + today.plusDays(1) + "\",\"to\":\"" + today.plusDays(2) + "\"}]");
        assertThat(found.toString()).doesNotContain("private");
    }

    @Test
    void theListIsSentAgainOnlyWhenItChanges() throws Exception {
        long doctor = OpdFixtures.doctor(jdbc, true);
        String device = device();
        String user = String.valueOf(OpdFixtures.user(jdbc));
        String grants = "appointment.manage:F";
        JsonNode first = pull(device, user, grants, null);

        JsonNode unchanged = pull(device, user, grants, first.get("cursor").asString());
        assertThat(unchanged.get("snapshots").isNull()).isTrue();

        LocalDate today = LocalDate.now(NumberSequenceService.HOSPITAL_ZONE);
        jdbc.update("INSERT INTO opd.leave (doctor_id, from_date, to_date, reason) VALUES (?, ?, ?, 'it')",
            doctor, today, today);
        JsonNode changed = pull(device, user, grants, unchanged.get("cursor").asString());
        assertThat(find(changed.get("snapshots").get("modules").get("opdDoctors").get("doctors"), doctor)
            .get("leave").size()).isEqualTo(1);
    }

    @Test
    void someoneWithoutAppointmentManageGetsNoDoctors() throws Exception {
        OpdFixtures.doctor(jdbc, true);

        assertThat(doctors("patient.view:F").isNull()).isTrue();
    }
}
