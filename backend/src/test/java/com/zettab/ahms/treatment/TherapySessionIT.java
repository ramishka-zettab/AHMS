package com.zettab.ahms.treatment;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.billing.PayerType;
import com.zettab.ahms.settings.SettingKeys;
import com.zettab.ahms.settings.SettingOverrides;
import com.zettab.ahms.settings.SettingsService;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** AHMS-65: booking sessions, one test per rule. Therapies take 60 minutes and the buffer is 15. */
class TherapySessionIT extends PackageItSupport {

    private static final String PATH = "/api/v1/treatment/sessions";
    private static final String MANAGE = "treatment.plan.manage:F";

    @Autowired
    SettingsService settings;

    @Autowired
    EntitlementService entitlements;

    private SettingOverrides overrides;
    private String roomType;
    private String pid;
    private long patient;
    private long therapy;
    private long room;
    private long therapist;

    @BeforeEach
    void setUp() {
        overrides = new SettingOverrides(jdbc, settings);
        overrides.set(SettingKeys.WARD_THERAPY_SLOT_TIMES, "08:00,09:00,09:15,10:00");
        overrides.set(SettingKeys.WARD_THERAPY_BUFFER, "15");
        overrides.set(SettingKeys.WARD_THERAPY_SAME_SEX, "YES");
        roomType = unique();
        pid = unique();
        patient = patient(pid, "FEMALE");
        therapy = therapy(1);
        room = room(roomType);
        therapist = therapist("FEMALE");
    }

    @AfterEach
    void tearDown() {
        overrides.close();
    }

    private long patient(String number, String sex) {
        return id("INSERT INTO patient.patient (pid, first_name, sex_code, date_of_birth, preferred_language, "
            + "patient_type_default) VALUES (?, 'Test', ?, DATE '1980-01-01', 'EN', 'PAYING')", number, sex);
    }

    private long therapy(int staff) {
        return id("INSERT INTO treatment.therapy (name_en, duration_minutes, room_type_code, staff_count, "
            + "price_item_id) VALUES (?, 60, ?, ?, ?)", unique(), roomType, staff,
            id("INSERT INTO billing.price_item (category, name_en, created_by) VALUES ('THERAPY', ?, 'test')",
                unique()));
    }

    private long room(String type) {
        return id("INSERT INTO treatment.therapy_room (name, room_type_code) VALUES (?, ?)", unique(), type);
    }

    private long therapist(String sex) {
        return therapist(Long.parseLong(newAccount()), sex);
    }

    private long therapist(long account, String sex) {
        return id("INSERT INTO treatment.therapist_profile (user_id, gender_code) VALUES (?, ?)", account, sex);
    }

    private String newAccount() {
        return String.valueOf(id("INSERT INTO core.app_user (username, display_name) VALUES (?, 'Test therapist')",
            unique().toLowerCase()));
    }

    private ObjectNode body(String time) {
        ObjectNode body = JSON.createObjectNode().put("pid", pid).put("therapyId", therapy).put("roomId", room)
            .put("date", today().plusDays(1).toString()).put("time", time);
        body.putArray("therapistIds").add(therapist);
        return body;
    }

    private HttpResponse<String> book(ObjectNode body) throws Exception {
        return send("POST", PATH, MANAGE, body.toString());
    }

    private JsonNode booked(ObjectNode body) throws Exception {
        HttpResponse<String> response = book(body);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return JSON.readTree(response.body());
    }

    private HttpResponse<String> leave(long id, String how, String reason) throws Exception {
        return send("POST", PATH + "/" + id + "/" + how, MANAGE, "{\"reasonCode\":\"" + reason + "\"}");
    }

    private JsonNode get(String path, String grants) throws Exception {
        HttpResponse<String> response = send("GET", path, grants, null);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    /** A plan of one therapy, and its line. */
    private long planLine(Long entitlement) throws Exception {
        ObjectNode plan = JSON.createObjectNode().put("startDate", today().toString());
        plan.put("entitlementId", entitlement);
        plan.putArray("lines").addObject().put("therapyId", therapy).put("fromDay", 1).put("toDay", 3)
            .put("frequency", "DAILY").put("time", "08:00");
        ObjectNode request = JSON.createObjectNode().put("pid", pid).put("requestKey", unique());
        request.set("plan", plan);
        return JSON.readTree(send("POST", "/api/v1/treatment/plans", MANAGE, request.toString()).body())
            .get("versions").get(0).get("lines").get(0).get("id").asLong();
    }

    @Test
    void aBookedSessionShowsOnItsDay() throws Exception {
        long id = booked(body("08:00")).get("id").asLong();
        JsonNode day = get(PATH + "?date=" + today().plusDays(1), MANAGE);
        assertThat(day.get("slotTimes").size()).isEqualTo(4);
        assertThat(day.get("bufferMinutes").asInt()).isEqualTo(15);
        assertThat(day.get("sameSexRule").asBoolean()).isTrue();
        assertThat(day.get("rooms").findValuesAsString("id")).contains(String.valueOf(room));
        assertThat(day.get("therapists").findValuesAsString("id")).contains(String.valueOf(therapist));
        JsonNode session = null;
        for (JsonNode found : day.get("sessions")) {
            session = found.get("id").asLong() == id ? found : session;
        }
        assertThat(session).isNotNull();
        assertThat(session.get("pid").asString()).isEqualTo(pid);
        assertThat(session.get("time").asString()).startsWith("08:00");
        assertThat(session.get("endsAt").asString()).startsWith("09:00");
        assertThat(session.get("freeFrom").asString()).startsWith("09:15");
        assertThat(session.get("status").asString()).isEqualTo("SCHEDULED");
        assertThat(session.get("therapistIds").get(0).asLong()).isEqualTo(therapist);
        assertThat(audited("THERAPY_SESSION_BOOKED", id)).isEqualTo(1);
        assertThat(get(PATH + "?date=" + today().plusDays(2), MANAGE).get("sessions").findValuesAsString("id"))
            .doesNotContain(String.valueOf(id));
    }

    @Test
    void aRoomIsNotBookedTwiceWithinTheSessionAndItsBuffer() throws Exception {
        booked(body("08:00"));
        pid = unique();
        patient(pid, "FEMALE");
        therapist = therapist("FEMALE");
        refused(book(body("09:00")), "roomId", "RoomBusy");
        booked(body("09:15"));
    }

    @Test
    void aTherapistIsNotBookedTwiceWithinTheSessionAndItsBuffer() throws Exception {
        booked(body("08:00"));
        pid = unique();
        patient(pid, "FEMALE");
        room = room(roomType);
        refused(book(body("09:00")), "therapistIds", "TherapistBusy");
        booked(body("09:15"));
    }

    @Test
    void aPatientIsNotBookedTwiceAtOneTime() throws Exception {
        booked(body("08:00"));
        room = room(roomType);
        therapist = therapist("FEMALE");
        refused(book(body("08:00")), "time", "PatientBusy");
        booked(body("09:00"));
    }

    @Test
    void theBufferIsASetting() throws Exception {
        overrides.set(SettingKeys.WARD_THERAPY_BUFFER, "0");
        booked(body("08:00"));
        booked(body("09:00"));
    }

    @Test
    void theTherapistHasTheSexOfThePatientWhileTheRuleIsOn() throws Exception {
        therapist = therapist("MALE");
        refused(book(body("08:00")), "therapistIds", "SameSex");
        overrides.set(SettingKeys.WARD_THERAPY_SAME_SEX, "NO");
        booked(body("08:00"));
    }

    @Test
    void aSessionStartsAtASlotTimeThatIsNotInThePast() throws Exception {
        refused(book(body("08:30")), "time", "SlotTime");
        refused(book(body("08:00").put("date", today().minusDays(1).toString())), "date", "NotInPast");
        overrides.set(SettingKeys.WARD_THERAPY_SLOT_TIMES, null);
        refused(book(body("08:00")), "time", "SlotTime");
    }

    @Test
    void aTherapyNeedsItsRoomTypeAndItsNumberOfTherapists() throws Exception {
        long fitting = room;
        room = room(unique());
        refused(book(body("08:00")), "roomId", "RoomType");
        room = fitting;
        therapy = therapy(2);
        refused(book(body("08:00")), "therapistIds", "StaffCount");
        ObjectNode two = body("08:00");
        two.putArray("therapistIds").add(therapist).add(therapist("FEMALE"));
        assertThat(booked(two).get("therapistIds").size()).isEqualTo(2);
    }

    @Test
    void whatIsOutOfUseOrUnknownIsNotBooked() throws Exception {
        refused(book(body("08:00").put("pid", "NOPE")), "pid", "Unknown");
        refused(book(body("08:00").put("planLineId", 0)), "planLineId", "Unknown");
        jdbc.update("UPDATE treatment.therapy_room SET active = false WHERE id = ?", room);
        refused(book(body("08:00")), "roomId", "Unknown");
        room = room(roomType);
        jdbc.update("UPDATE treatment.therapist_profile SET active = false WHERE id = ?", therapist);
        refused(book(body("08:00")), "therapistIds", "Unknown");
        jdbc.update("UPDATE treatment.therapy SET active = false WHERE id = ?", therapy);
        refused(book(body("08:00")), "therapyId", "Unknown");
    }

    /** Two screens book the same room at the same moment: one wins, the other is told why. */
    @Test
    void twoBookingsAtTheSameMomentGiveOneSession() throws Exception {
        String first = body("08:00").toString();
        pid = unique();
        patient(pid, "FEMALE");
        therapist = therapist("FEMALE");
        String second = body("08:00").toString();
        user();
        CyclicBarrier start = new CyclicBarrier(2);
        try (ExecutorService threads = Executors.newFixedThreadPool(2)) {
            List<Callable<Integer>> both = List.of(first, second).stream().<Callable<Integer>>map(body -> () -> {
                start.await();
                return send("POST", PATH, MANAGE, body).statusCode();
            }).toList();
            int sum = 0;
            for (Future<Integer> status : threads.invokeAll(both)) {
                sum += status.get();
            }
            assertThat(sum).isEqualTo(201 + 400);
        }
    }

    @Test
    void aCancelledOrMissedSessionSaysWhyAndFreesItsTime() throws Exception {
        long cancelled = booked(body("08:00")).get("id").asLong();
        refused(leave(cancelled, "cancel", "NOPE"), "reasonCode", "UnknownCode");
        assertThat(JSON.readTree(leave(cancelled, "cancel", "PATIENT_REQUEST").body()).get("status").asString())
            .isEqualTo("CANCELLED");
        assertThat(leave(cancelled, "no-show", "NOT_REACHED").statusCode()).isEqualTo(409);
        long missed = booked(body("08:00")).get("id").asLong();
        JsonNode after = JSON.readTree(leave(missed, "no-show", "NOT_REACHED").body());
        assertThat(after.get("status").asString()).isEqualTo("NO_SHOW");
        assertThat(after.get("reasonCode").asString()).isEqualTo("NOT_REACHED");
        booked(body("08:00"));
        assertThat(audited("THERAPY_SESSION_CANCELLED", cancelled)).isEqualTo(1);
        assertThat(audited("THERAPY_SESSION_NO_SHOW", missed)).isEqualTo(1);
        assertThat(leave(0, "cancel", "PATIENT_REQUEST").statusCode()).isEqualTo(404);
    }

    @Test
    void mySessionsShowsOnlyMineWithAllergiesAndSessionsLeft() throws Exception {
        overrides.set(SettingKeys.LIMITS_PACKAGE_VALIDITY, "30");
        long sold = entitlements.sell(new PackageSale(patient, visit(patient, "PAYING", 0), null, PayerType.PAYING,
            packageOf(5), unique(), user())).id();
        jdbc.update("UPDATE patient.patient SET allergy_status = 'RECORDED' WHERE id = ?", patient);
        jdbc.update("INSERT INTO patient.allergy (patient_id, substance, recorded_by) VALUES (?, 'Test oil', ?)",
            patient, Long.valueOf(user()));
        therapist = therapist(Long.parseLong(user()), "FEMALE");
        long mine = booked(body("08:00").put("planLineId", planLine(sold))).get("id").asLong();
        pid = unique();
        patient(pid, "FEMALE");
        room = room(roomType);
        therapist = therapist("FEMALE");
        booked(body("08:00"));

        JsonNode sessions = get(PATH + "/mine?date=" + today().plusDays(1), "therapy.session.record:L");
        assertThat(sessions.size()).isEqualTo(1);
        JsonNode session = sessions.get(0);
        assertThat(session.get("id").asLong()).isEqualTo(mine);
        assertThat(session.get("sessionsLeft").asInt()).isEqualTo(5);
        assertThat(session.get("allergyStatus").asString()).isEqualTo("RECORDED");
        assertThat(session.get("allergies").get(0).get("substance").asString()).isEqualTo("Test oil");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit.audit_event WHERE action = 'PATIENT_RECORD_VIEWED' "
            + "AND entity_id = ? AND details::text LIKE '%my-sessions%'", Integer.class, String.valueOf(patient)))
            .isEqualTo(1);
    }

    @Test
    void onlyTheRightGrantOpensEachCall() throws Exception {
        String day = PATH + "?date=" + today();
        String reason = "{\"reasonCode\":\"OTHER\"}";
        for (String[] call : new String[][] {{"GET", day, null}, {"POST", PATH, body("08:00").toString()},
            {"POST", PATH + "/1/cancel", reason}, {"POST", PATH + "/1/no-show", reason}}) {
            assertThat(send(call[0], call[1], null, call[2]).statusCode()).as(call[1]).isEqualTo(401);
            assertThat(send(call[0], call[1], "therapy.session.record:F", call[2]).statusCode()).as(call[1])
                .isEqualTo(403);
            assertThat(send(call[0], call[1], "treatment.plan.manage:L", call[2]).statusCode()).as(call[1])
                .isEqualTo(403);
        }
        assertThat(send("GET", PATH + "/mine?date=" + today(), MANAGE, null).statusCode()).isEqualTo(403);
    }
}
