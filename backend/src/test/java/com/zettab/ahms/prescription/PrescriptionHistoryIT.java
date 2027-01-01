package com.zettab.ahms.prescription;

import static com.zettab.ahms.prescription.PrescriptionFixtures.medicine;
import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.numbering.NumberSequenceService;
import com.zettab.ahms.refdata.RefItemChange;
import com.zettab.ahms.refdata.RefLabels;
import com.zettab.ahms.refdata.ReferenceDataService;
import com.zettab.ahms.support.PostgresIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** AHMS-116: prescriptions in the patient's clinical history, with synthetic data only. */
class PrescriptionHistoryIT extends PostgresIntegrationTest {

    private static final String PHARMACIST = "prescription.enter:F,prescription.verify:F";
    private static final String DOCTOR = "consultation.view:F,patient.view:F";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ReferenceDataService referenceData;

    private final HttpClient http = HttpClient.newHttpClient();

    private JsonNode send(String method, String path, String user, String grants, Object body) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1" + path))
            .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)))
            .header("Content-Type", "application/json").header("X-Test-User", user)
            .header("X-Test-Grants", grants).build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(response.body()).isBetween(200, 204);
        return response.body().isEmpty() ? null : JSON.readTree(response.body());
    }

    @Test
    void aPrescriptionShowsItsMedicinesAndStaysVisibleWhenEnteredInError() throws Exception {
        String user = String.valueOf(PrescriptionFixtures.user(jdbc));
        long doctor = PrescriptionFixtures.doctor(jdbc, true);
        long patient = PrescriptionFixtures.patient(jdbc);
        long visit = PrescriptionFixtures.visit(jdbc, patient, doctor,
            LocalDate.now(NumberSequenceService.HOSPITAL_ZONE));
        long item = medicine(jdbc, false);
        String paperNo = PrescriptionFixtures.paper(jdbc);
        JsonNode saved = send("POST", "/prescriptions", user, PHARMACIST,
            Map.of("entryKey", UUID.randomUUID().toString(), "visitId", visit, "doctorId", doctor,
                "paperNo", paperNo, "checked", true, "lines", List.of(Map.of("itemId", item, "dose", "10 g",
                    "frequencyCode", "TWICE_DAILY", "days", 5, "qty", 50))));
        long id = saved.get("id").asLong();

        JsonNode event = history(patient, user);

        assertThat(event.get("type").asString()).isEqualTo("PRESCRIPTION");
        assertThat(event.get("reference").asString()).isEqualTo(paperNo);
        assertThat(event.get("sourceId").asLong()).isEqualTo(id);
        JsonNode details = event.get("details");
        assertThat(details.get("rxNo").asString()).isEqualTo(saved.get("rxNo").asString());
        assertThat(details.get("doctorName").asString()).isNotBlank();
        assertThat(details.get("medicine1").asString()).startsWith("Rx T");
        assertThat(details.get("dose1").asString()).isEqualTo("10 g");
        assertThat(details.get("frequency1").asString()).isEqualTo("Twice a day");
        assertThat(details.get("days1").asString()).isEqualTo("5");
        assertThat(details.get("qty1").asString()).isEqualTo("50");
        assertThat(details.get("unit1").asString()).isEqualTo("g");
        assertThat(details.has("when1")).isFalse();
        assertThat(details.has("prescriptionState")).isFalse();

        // A code retired since the prescription was written still reads as its label.
        frequencyTwiceDaily("IT-SI", false, user);
        try {
            JsonNode retired = history(patient, user).get("details");
            assertThat(retired.get("frequency1").asString()).isEqualTo("Twice a day");
            assertThat(retired.get("frequency1Si").asString()).isEqualTo("IT-SI");
        } finally {
            frequencyTwiceDaily(null, true, user);
        }

        send("POST", "/prescriptions/" + id + "/entered-in-error", user, PHARMACIST, Map.of("reason", "wrong paper"));

        JsonNode corrected = history(patient, user).get("details");
        assertThat(corrected.get("prescriptionState").asString()).isEqualTo("ENTERED_IN_ERROR");
        assertThat(corrected.get("errorReason").asString()).isEqualTo("wrong paper");
    }

    private void frequencyTwiceDaily(String si, boolean active, String actor) {
        int order = jdbc.queryForObject("SELECT i.sort_order FROM core.ref_item i JOIN core.ref_list l "
            + "ON l.id = i.list_id WHERE l.list_key = 'medicine_frequency' AND i.code = 'TWICE_DAILY'", Integer.class);
        referenceData.updateItem("medicine_frequency", "TWICE_DAILY",
            new RefItemChange(new RefLabels("Twice a day", si, null), order, active), actor, "127.0.0.1");
    }

    private JsonNode history(long patient, String user) throws Exception {
        JsonNode items = send("GET", "/patients/" + patient + "/history?type=PRESCRIPTION", user, DOCTOR, null)
            .get("items");
        assertThat(items.size()).isEqualTo(1);
        return items.get(0);
    }
}
