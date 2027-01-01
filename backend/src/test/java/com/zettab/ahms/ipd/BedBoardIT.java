package com.zettab.ahms.ipd;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** AHMS-79: what the bed board shows to whom, and the changes made on it. */
class BedBoardIT extends BedItSupport {

    private static final String NURSE = "bed.allocate:F";
    private static final String DOCTOR = "bed.allocate:F,admission.create:F";
    private static final String RECEPTION = "bed.allocate:L";
    private static final String BOARD = "/api/v1/ipd/bed-board";

    private long bed;
    private long otherBed;

    @BeforeEach
    void twoWards() {
        bed = IpdTestData.bedOfKind(jdbc, "PAYING");
        otherBed = IpdTestData.bedOfKind(jdbc, "NON_PAYING");
        wards = wardOf(bed);
    }

    private JsonNode board(String grants) throws Exception {
        return JSON.readTree(send("GET", BOARD, grants, null).body());
    }

    private static JsonNode find(JsonNode board, long bed) {
        for (JsonNode ward : board.get("wards")) {
            for (JsonNode found : ward.get("beds")) {
                if (found.get("id").asLong() == bed) {
                    return found;
                }
            }
        }
        return null;
    }

    private int change(String grants, long id, String from, String to, String reason) throws Exception {
        return send("POST", BOARD + "/beds/" + id + "/state", grants, stateBody(id, from, to, reason)).statusCode();
    }

    private long admit(long patient, long bedId, int daysAgo, Integer stay) {
        long admission = jdbc.queryForObject("INSERT INTO ipd.admission (admission_no, patient_id, doctor_id, "
                + "ward_type, admitted_at, expected_discharge_date, created_by) VALUES (?, ?, ?, 'PAYING', "
                + "now() - make_interval(days => ?), (now() AT TIME ZONE 'Asia/Colombo')::date - ?::int + ?::int, 'test') "
                + "RETURNING id", Long.class, IpdTestData.code(), patient, IpdTestData.doctor(jdbc), daysAgo, daysAgo,
            stay == null ? null : stay - 1);
        IpdTestData.allocate(jdbc, admission, bedId);
        return admission;
    }

    @Test
    void theBoardNeedsTheKeyAndChangesNeedItInFull() throws Exception {
        assertThat(send("GET", BOARD, null, null).statusCode()).isEqualTo(401);
        assertThat(send("GET", BOARD, "settings.edit:F", null).statusCode()).isEqualTo(403);
        assertThat(change(null, bed, "FREE", "BLOCKED", "Test")).isEqualTo(401);
        assertThat(change("settings.edit:F", bed, "FREE", "BLOCKED", "Test")).isEqualTo(403);
        assertThat(change(RECEPTION, bed, "FREE", "BLOCKED", "Test")).isEqualTo(403);
        assertThat(state(bed)).isEqualTo("FREE");
    }

    @Test
    void aNurseSeesTheirOwnWardWithPatientAndDay() throws Exception {
        long patient = IpdTestData.patient(jdbc);
        admit(patient, bed, 3, 14);
        JsonNode board = board(NURSE);
        assertThat(board.get("wards")).hasSize(1);
        assertThat(board.get("canChange").asBoolean()).isTrue();
        JsonNode shown = find(board, bed);
        assertThat(shown.get("state").asString()).isEqualTo("OCCUPIED");
        assertThat(shown.get("patient").get("name").asString()).startsWith("Test");
        assertThat(shown.get("patient").get("day").asInt()).isEqualTo(4);
        assertThat(shown.get("patient").get("days").asInt()).isEqualTo(14);
        // The screen asks every few seconds; a view is audited once a day.
        board(NURSE);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit.audit_event WHERE action = 'PATIENT_RECORD_VIEWED' "
            + "AND entity_id = ? AND user_id = ?", Integer.class, String.valueOf(patient), user())).isEqualTo(1);
    }

    @Test
    void withoutAnExpectedDischargeThereIsNoLastDay() throws Exception {
        admit(IpdTestData.patient(jdbc), bed, 0, null);
        JsonNode patient = find(board(NURSE), bed).get("patient");
        assertThat(patient.get("day").asInt()).isEqualTo(1);
        assertThat(patient.get("days").isNull()).isTrue();
    }

    @Test
    void aUserWithoutAWardSeesNoneAndOneWhoAdmitsSeesAll() throws Exception {
        wards = "";
        assertThat(board(NURSE).get("wards")).isEmpty();
        assertThat(find(board(DOCTOR), bed)).isNotNull();
        assertThat(find(board(DOCTOR), otherBed)).isNotNull();
        assertThat(change(DOCTOR, otherBed, "FREE", "RESERVED", "Test")).isEqualTo(204);
    }

    @Test
    void receptionSeesWhichBedsAreFreeInEveryWardAndNoPatientOrReason() throws Exception {
        admit(IpdTestData.patient(jdbc), bed, 0, null);
        assertThat(change(DOCTOR, otherBed, "FREE", "BLOCKED", "Secret reason")).isEqualTo(204);
        JsonNode board = board(RECEPTION);
        assertThat(board.get("patients").asBoolean()).isFalse();
        assertThat(board.get("canChange").asBoolean()).isFalse();
        assertThat(find(board, bed).get("state").asString()).isEqualTo("OCCUPIED");
        assertThat(find(board, bed).get("patient").isNull()).isTrue();
        assertThat(find(board, otherBed).get("state").asString()).isEqualTo("BLOCKED");
        assertThat(board.toString()).doesNotContain("Secret reason");
    }

    @Test
    void aBedGoesThroughItsStates() throws Exception {
        assertThat(change(NURSE, bed, "FREE", "RESERVED", "Arrives tomorrow")).isEqualTo(204);
        assertThat(find(board(NURSE), bed).get("reason").asString()).isEqualTo("Arrives tomorrow");
        assertThat(change(NURSE, bed, "RESERVED", "FREE", null)).isEqualTo(204);
        assertThat(change(NURSE, bed, "FREE", "BLOCKED", "Broken")).isEqualTo(204);
        assertThat(change(NURSE, bed, "BLOCKED", "FREE", "Repaired")).isEqualTo(204);
        long admission = admit(IpdTestData.patient(jdbc), bed, 0, null);
        assertThat(change(NURSE, bed, "OCCUPIED", "FREE", "Test")).isEqualTo(400);
        discharge(admission);
        assertThat(find(board(NURSE), bed).get("state").asString()).isEqualTo("CLEANING");
        assertThat(change(NURSE, bed, "CLEANING", "FREE", null)).isEqualTo(204);
        assertThat(state(bed)).isEqualTo("FREE");
        assertThat(audited("BED_STATE_CHANGED", "bed", bed)).isEqualTo(5);
    }

    private void discharge(long admission) {
        // One statement, so one transaction.
        jdbc.update("WITH done AS (UPDATE ipd.admission SET status = 'DISCHARGED', discharged_at = now() WHERE id = ? "
            + "RETURNING id) UPDATE ipd.bed_allocation SET during = tstzrange(lower(during), clock_timestamp()) "
            + "WHERE admission_id = (SELECT id FROM done)", admission);
    }

    @Test
    void aBedChangedMeanwhileOrOutsideTheWardIsNotChanged() throws Exception {
        assertThat(change(NURSE, bed, "FREE", "RESERVED", "First")).isEqualTo(204);
        assertThat(change(NURSE, bed, "FREE", "RESERVED", "Second")).isEqualTo(409);
        assertThat(find(board(NURSE), bed).get("reason").asString()).isEqualTo("First");
        assertThat(change(NURSE, otherBed, "FREE", "BLOCKED", "Test")).isEqualTo(404);
        assertThat(change(NURSE, 0, "FREE", "BLOCKED", "Test")).isEqualTo(404);
        assertThat(refusals(send("POST", BOARD + "/beds/" + bed + "/state", NURSE, stateBody(bed, "RESERVED", "BLOCKED", null))))
            .containsExactly("reason NotBlank");
    }

    @Test
    void whatIsOutOfUseIsNotOnTheBoard() throws Exception {
        jdbc.update("UPDATE ipd.room SET active = false WHERE id = (SELECT room_id FROM ipd.bed WHERE id = ?)", bed);
        assertThat(find(board(DOCTOR), bed)).isNull();
        assertThat(change(DOCTOR, bed, "FREE", "BLOCKED", "Test")).isEqualTo(404);
    }

    private int sendState(ObjectNode body) throws Exception {
        return send("POST", BOARD + "/beds/" + bed + "/state", NURSE, body).statusCode();
    }

    /** The bed is reserved again, but not by the reservation the person saw. */
    @Test
    void aStateThatOnlyLooksTheSameIsNotChanged() throws Exception {
        assertThat(change(NURSE, bed, "FREE", "RESERVED", "Mine")).isEqualTo(204);
        assertThat(find(board(NURSE), bed).get("mark").asString()).isEqualTo(mark(bed));
        ObjectNode release = stateBody(bed, "RESERVED", "FREE", null);
        assertThat(change(NURSE, bed, "RESERVED", "FREE", null)).isEqualTo(204);
        assertThat(change(NURSE, bed, "FREE", "RESERVED", "Theirs")).isEqualTo(204);
        assertThat(sendState(release)).isEqualTo(409);
        assertThat(find(board(NURSE), bed).get("reason").asString()).isEqualTo("Theirs");
        release.remove("seen");
        assertThat(refusals(send("POST", BOARD + "/beds/" + bed + "/state", NURSE, release)))
            .containsExactly("seen NotNull");
    }

    /** The answer was lost, and the person saves again. */
    @Test
    void theSameChangeAgainChangesTheBedOnce() throws Exception {
        ObjectNode block = stateBody(bed, "FREE", "BLOCKED", "Broken").put("mark", UUID.randomUUID().toString());
        assertThat(sendState(block)).isEqualTo(204);
        assertThat(sendState(block)).isEqualTo(204);
        assertThat(audited("BED_STATE_CHANGED", "bed", bed)).isEqualTo(1);
    }
}
