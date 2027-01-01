package com.zettab.ahms.treatment;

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

/** AHMS-69: sessions recorded on an offline computer and uploaded later, and the list it works from. */
class SessionRecordSyncIT extends SessionItSupport {

    private static final String START = "treatment.session-start";
    private static final String END = "treatment.session-end";

    @Autowired
    DeviceService devices;

    private String device;
    private String credential;
    private long seq;

    @BeforeEach
    void registerComputer() {
        device = "S" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
        credential = devices.register(device, "Therapy room", false, "session-it").credential();
        seq = 0;
    }

    private ObjectNode change(String type, long session, ObjectNode payload) {
        String now = Instant.now().truncatedTo(ChronoUnit.SECONDS).toString();
        ObjectNode change = JSON.createObjectNode().put("seq", ++seq).put("idempotencyKey", unique())
            .put("type", type).put("eventAt", now).put("enteredAt", now).put("enteredBy", user());
        change.set("payload", payload.put("sessionId", session));
        return change;
    }

    private JsonNode call(String path, String grants, String body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Content-Type", "application/json").header("X-Device-Credential", credential)
            .header("X-Test-User", user()).header("X-Test-Grants", grants);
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

    @Test
    void aSessionRecordedOfflineIsAppliedOnceAlsoWhenSentAgain() throws Exception {
        long id = session(planLine(soldPackage(3)), 0, 8);
        long single = session(null, 0, 10);
        ObjectNode[] batch = {change(START, id, startBody(120, 80)), change(END, id, endBody("DONE", null)),
            change(START, single, startBody(120, 80)), change(END, single, endBody("DONE", null))};
        assertThat(upload(RECORD, batch)).containsOnly("APPLIED").hasSize(4);
        assertThat(upload(RECORD, batch)).containsOnly("APPLIED again").hasSize(4);
        assertThat(status(id)).isEqualTo("DONE");
        assertThat(uses(id)).isEqualTo(1);
        assertThat(charges(id)).isEmpty();
        assertThat(charges(single)).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit.audit_event WHERE action LIKE 'THERAPY_SESSION_%' "
            + "AND entity_id = ? AND device_id = ?", Integer.class, String.valueOf(id), device)).isEqualTo(2);
    }

    /** Also one queued by a computer that did not yet say what it had seen. */
    @Test
    void aSkipUploadedForASessionAnotherTherapistRunsIsRefusedUnlessItKnewThat() throws Exception {
        long id = session(null, 0, 8);
        startedByColleague(id);
        // The offline computer's own start is refused; the skip queued behind it saw only that start.
        assertThat(upload(RECORD, change(START, id, startBody(120, 80)),
            change(END, id, endBody("SKIPPED", "OTHER", "SCHEDULED")), change(END, id, endBody("SKIPPED", "OTHER"))))
            .containsExactly("REJECTED SESSION_CLOSED", "REJECTED SESSION_CLOSED", "REJECTED SESSION_CLOSED");
        assertThat(status(id)).isEqualTo("IN_PROGRESS");
        assertThat(upload(RECORD, change(END, id, endBody("SKIPPED", "OTHER", "IN_PROGRESS"))))
            .containsExactly("APPLIED");
        assertThat(status(id)).isEqualTo("SKIPPED");
    }

    @Test
    void aTherapistsOwnOfflineStartAndSkipAreAppliedAlsoWhenSentAgain() throws Exception {
        long id = session(null, 0, 8);
        ObjectNode[] batch = {change(START, id, startBody(120, 80)),
            change(END, id, endBody("SKIPPED", "OTHER", "SCHEDULED"))};
        assertThat(upload(RECORD, batch)).containsExactly("APPLIED", "APPLIED");
        assertThat(upload(RECORD, batch)).containsExactly("APPLIED again", "APPLIED again");
        assertThat(status(id)).isEqualTo("SKIPPED");
    }

    /** The answer to the online call was lost, so the computer saved the same start for upload. */
    @Test
    void aStartTheServerAlreadyHasIsNotRefused() throws Exception {
        long id = session(null, 0, 8);
        assertThat(send("POST", PATH + id + "/start", RECORD, startBody(120, 80).toString()).statusCode())
            .isEqualTo(204);
        assertThat(upload(RECORD, change(START, id, startBody(120, 80)))).containsExactly("APPLIED");
        assertThat(audited("THERAPY_SESSION_STARTED", id)).isEqualTo(1);
    }

    @Test
    void aRuleMissedByTheTimeOfTheUploadIsRecordedAndMarked() throws Exception {
        therapy = therapy(true);
        window("100", "140", "60", "90");
        long id = session(null, 0, 8);
        assertThat(upload(RECORD, change(START, id, startBody(150, 80)))).containsExactly("APPLIED");
        assertThat(status(id)).isEqualTo("IN_PROGRESS");
        JsonNode mine = JSON.readTree(send("GET", PATH + "mine?date=" + today(), RECORD, null).body()).get(0);
        assertThat(mine.get("ruleMissed").asString()).isEqualTo("BP_OUTSIDE_WINDOW");
        assertThat(mine.get("usesHeat").asBoolean()).isTrue();
    }

    @Test
    void whatCannotBeAppliedIsRefusedAndNeverBlocksTheQueue() throws Exception {
        long cancelled = session(null, 0, 8);
        jdbc.update("UPDATE treatment.therapy_session SET status = 'CANCELLED', reason_code = 'OTHER' WHERE id = ?",
            cancelled);
        long id = session(null, 0, 10);
        assertThat(upload(RECORD, change(START, cancelled, startBody(120, 80)), change(START, 0, startBody(120, 80)),
            change(START, id, JSON.createObjectNode()), change(END, id, endBody("NO_SHOW", "OTHER")),
            change(END, id, endBody("SKIPPED", "\u0000")), change(START, id, startBody(120, 80))))
            .containsExactly("REJECTED SESSION_CLOSED", "REJECTED NOT_FOUND", "REJECTED VALIDATION_FAILED",
                "REJECTED VALIDATION_FAILED", "REJECTED VALIDATION_FAILED", "APPLIED");
        assertThat(upload("appointment.manage:F", change(END, id, endBody("DONE", null))))
            .containsExactly("REJECTED FORBIDDEN");
    }

    @Test
    void theComputerKeepsOnlyTheTherapistsOwnSessionsOfTodayAndTomorrow() throws Exception {
        long now = session(null, 0, 8);
        long next = session(null, 1, 8);
        session(null, 2, 8);
        long mine = therapist;
        therapist = id("INSERT INTO treatment.therapist_profile (user_id, gender_code) VALUES (?, 'M')",
            id("INSERT INTO core.app_user (username, display_name) VALUES (?, 'Other therapist')",
                unique().toLowerCase()));
        session(null, 0, 10);
        therapist = mine;

        JsonNode days = pulled(RECORD);
        assertThat(days.size()).isEqualTo(2);
        assertThat(days.get(0).get("date").asString()).isEqualTo(today().toString());
        assertThat(days.get(0).get("sessions").findValuesAsString("id")).containsExactly(String.valueOf(now));
        assertThat(days.get(1).get("sessions").findValuesAsString("id")).containsExactly(String.valueOf(next));
        assertThat(jdbc.queryForObject("SELECT details->>'snapshotRecords' FROM audit.audit_event "
            + "WHERE action = 'SYNC_PULLED' AND device_id = ?", String.class, device)).isEqualTo("1");
        assertThat(pulled("treatment.plan.manage:F").isNull()).isTrue();
    }

    private JsonNode pulled(String grants) throws Exception {
        return call("/api/v1/sync/changes?deviceId=" + device, grants, null).get("snapshots").get("modules")
            .get("therapySessions");
    }
}
