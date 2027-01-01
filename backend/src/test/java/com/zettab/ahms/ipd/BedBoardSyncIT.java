package com.zettab.ahms.ipd;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.sync.DeviceService;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** AHMS-79: offline, only the ward's main computer changes beds (Q30), and every computer can show the board. */
class BedBoardSyncIT extends BedItSupport {

    private static final String NURSE = "bed.allocate:F";

    @Autowired
    DeviceService devices;

    private long bed;
    private String device;
    private String credential;
    private long seq;

    @BeforeEach
    void ward() {
        bed = IpdTestData.bedOfKind(jdbc, "NON_PAYING");
        wards = wardOf(bed);
    }

    private void computer(String department, boolean wardMain) {
        device = "B" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
        credential = devices.register(device, department, wardMain, "bed-it").credential();
        seq = 0;
    }

    private ObjectNode change(String from, String to, String reason) {
        String now = Instant.now().truncatedTo(ChronoUnit.SECONDS).toString();
        ObjectNode change = JSON.createObjectNode().put("seq", ++seq).put("idempotencyKey", UUID.randomUUID().toString())
            .put("type", "ipd.bed-state").put("eventAt", now).put("enteredAt", now).put("enteredBy", user());
        change.set("payload", stateBody(from, to, reason).put("bedId", bed));
        return change;
    }

    private JsonNode call(String path, String grants, String body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Content-Type", "application/json").header("X-Device-Credential", credential)
            .header("X-Test-User", user()).header("X-Test-Grants", grants).header("X-Test-Wards", wards);
        HttpResponse<String> response = HttpClient.newHttpClient().send((body == null ? request
            : request.POST(HttpRequest.BodyPublishers.ofString(body))).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    private List<String> upload(String grants, ObjectNode... changes) throws Exception {
        ObjectNode batch = JSON.createObjectNode().put("deviceId", device);
        batch.putArray("changes").addAll(List.of(changes));
        List<String> outcomes = new ArrayList<>();
        for (JsonNode result : call("/api/v1/sync/upload", grants, batch.toString()).get("results")) {
            outcomes.add(result.get("status").asString()
                + (result.get("code").isNull() ? "" : " " + result.get("code").asString())
                + (result.get("replayed").asBoolean() ? " again" : ""));
        }
        return outcomes;
    }

    private int history() {
        return jdbc.queryForObject("SELECT count(*) FROM ipd.bed_state_change WHERE bed_id = ?", Integer.class, bed);
    }

    @Test
    void theMainComputerOfTheWardChangesItsBedsOnce() throws Exception {
        computer(" " + wards.toLowerCase(), true);
        ObjectNode[] batch = {change("FREE", "RESERVED", "Test"), change("RESERVED", "FREE", null),
            change("FREE", "BLOCKED", "Broken")};
        assertThat(upload(NURSE, batch)).containsOnly("APPLIED").hasSize(3);
        assertThat(upload(NURSE, batch)).containsOnly("APPLIED again").hasSize(3);
        assertThat(state(bed)).isEqualTo("BLOCKED");
        assertThat(history()).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit.audit_event WHERE action = 'BED_STATE_CHANGED' "
            + "AND entity_id = ? AND device_id = ?", Integer.class, String.valueOf(bed), device)).isEqualTo(3);
    }

    @Test
    void anyOtherComputerIsRefused() throws Exception {
        computer(wards, false);
        assertThat(upload(NURSE, change("FREE", "BLOCKED", "Test"))).containsExactly("REJECTED NOT_WARD_MAIN");
        computer("Another ward " + UUID.randomUUID(), true);
        assertThat(upload(NURSE, change("FREE", "BLOCKED", "Test"))).containsExactly("REJECTED NOT_WARD_MAIN");
        assertThat(state(bed)).isEqualTo("FREE");
    }

    @Test
    void whatCannotBeAppliedIsRefusedAndNeverBlocksTheQueue() throws Exception {
        computer(wards, true);
        jdbc.update("UPDATE ipd.bed SET state = 'CLEANING' WHERE id = ?", bed);
        assertThat(upload(NURSE, change("FREE", "RESERVED", "Test"),
            change("FREE", "NOWHERE", "Test"), change("CLEANING", "BLOCKED", null),
            change("CLEANING", "FREE", null))).containsExactly("REJECTED BED_CHANGED", "REJECTED VALIDATION_FAILED",
            "REJECTED VALIDATION_FAILED", "APPLIED");
        // Cleaned on another computer as well: as wanted already.
        assertThat(upload(NURSE, change("CLEANING", "FREE", null))).containsExactly("APPLIED");
        assertThat(history()).isEqualTo(1);
        assertThat(upload("bed.allocate:L", change("FREE", "BLOCKED", "Test"))).containsExactly("REJECTED FORBIDDEN");
        String own = wards;
        wards = "";
        assertThat(upload(NURSE, change("FREE", "BLOCKED", "Test"))).containsExactly("REJECTED NOT_FOUND");
        wards = own;
    }

    @Test
    void theBoardIsKeptOnTheComputerOfWhoMaySeeIt() throws Exception {
        computer("Ward office", false);
        IpdTestData.allocate(jdbc, IpdTestData.admission(jdbc, IpdTestData.patient(jdbc), IpdTestData.doctor(jdbc),
            "NON_PAYING"), bed);
        JsonNode kept = call("/api/v1/sync/changes?deviceId=" + device, NURSE, null).get("snapshots").get("modules").get("bedBoard");
        assertThat(kept.get("wards")).hasSize(1);
        assertThat(kept.get("wards").get(0).get("beds").get(0).get("patient").get("day").asInt()).isEqualTo(1);
        assertThat(call("/api/v1/sync/changes?deviceId=" + device, "patient.create:F", null).get("snapshots").get("modules").get("bedBoard")
            .isNull()).isTrue();
    }
}
