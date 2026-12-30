package com.zettab.ahms.opd;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.numbering.NumberSequenceService;
import com.zettab.ahms.settings.SettingKeys;
import com.zettab.ahms.settings.SettingsService;
import com.zettab.ahms.settings.TestSettings;
import com.zettab.ahms.support.PostgresIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** AHMS-93: weekly sessions, leave, the week view and free appointment slots. */
class ScheduleIT extends PostgresIntegrationTest {

    private static final String GRANT = "appointment.manage:F";

    @Autowired
    WalkInService walkIns;

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    SettingsService settings;

    private final ObjectMapper json = new ObjectMapper();
    private long doctor;

    @BeforeEach
    void setUp() {
        doctor = OpdFixtures.doctor(jdbc, true);
    }

    @AfterEach
    void removeRows() {
        jdbc.update("DELETE FROM opd.appointment WHERE doctor_id = ?", doctor);
        jdbc.update("DELETE FROM opd.leave WHERE doctor_id = ?", doctor);
        jdbc.update("DELETE FROM opd.schedule WHERE doctor_id = ?", doctor);
        TestSettings.set(jdbc, settings, SettingKeys.LIMITS_TOKEN_SLOT, "10");
    }

    private static LocalDate today() {
        return LocalDate.now(NumberSequenceService.HOSPITAL_ZONE);
    }

    private HttpResponse<String> call(String method, String path, String grants, String body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port
                + "/api/v1/opd" + path))
            .header("Content-Type", "application/json")
            .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body));
        if (grants != null) {
            request.header("X-Test-User", "it-" + UUID.randomUUID()).header("X-Test-Grants", grants);
        }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> addSession(int weekday, String start, String end) throws Exception {
        return call("POST", "/doctors/" + doctor + "/sessions", GRANT,
            "{\"weekday\":" + weekday + ",\"start\":\"" + start + "\",\"end\":\"" + end + "\"}");
    }

    private HttpResponse<String> addLeave(LocalDate from, LocalDate to) throws Exception {
        return call("POST", "/doctors/" + doctor + "/leave", GRANT,
            "{\"from\":\"" + from + "\",\"to\":\"" + to + "\",\"reason\":\"Conference\"}");
    }

    private long appointment(LocalDate day, String time, String status) {
        return jdbc.queryForObject("INSERT INTO opd.appointment (patient_id, doctor_id, starts_at, status, "
                + "cancel_reason_code, created_by) VALUES (?, ?, ?, ?, ?, 'it') RETURNING id", Long.class,
            OpdFixtures.patient(jdbc, "PAYING", "ACTIVE"), doctor,
            Timestamp.from(day.atTime(LocalTime.parse(time)).atZone(NumberSequenceService.HOSPITAL_ZONE)
                .toInstant()), status, status.equals("CANCELLED") ? "PATIENT_REQUEST" : null);
    }

    private JsonNode find(JsonNode list, String field, long value) {
        for (JsonNode node : list) {
            if (node.get(field).asLong() == value) {
                return node;
            }
        }
        throw new AssertionError("no " + field + " " + value);
    }

    private JsonNode week() throws Exception {
        return json.readTree(call("GET", "/schedules/week", GRANT, null).body());
    }

    private JsonNode todayCell() throws Exception {
        return find(week().get("doctors"), "doctorId", doctor).get("days")
            .get(today().getDayOfWeek().getValue() - 1);
    }

    private List<String> slots(LocalDate date) throws Exception {
        HttpResponse<String> response = call("GET", "/doctors/" + doctor + "/slots?date=" + date, GRANT, null);
        assertThat(response.statusCode()).isEqualTo(200);
        List<String> slots = new ArrayList<>();
        json.readTree(response.body()).forEach(slot -> slots.add(slot.asString().substring(0, 5)));
        return slots;
    }

    @Test
    void notSignedInIs401AndAnotherKeyIs403() throws Exception {
        String session = "{\"weekday\":1,\"start\":\"08:00\",\"end\":\"09:00\"}";
        String leave = "{\"from\":\"" + today() + "\",\"to\":\"" + today() + "\",\"reason\":\"it\"}";
        String[][] requests = {
            {"GET", "/schedules/week", null},
            {"POST", "/doctors/" + doctor + "/sessions", session},
            {"DELETE", "/sessions/1", null},
            {"POST", "/doctors/" + doctor + "/leave", leave},
            {"DELETE", "/leave/1", null},
            {"GET", "/doctors/" + doctor + "/slots?date=" + today(), null},
        };
        for (String[] request : requests) {
            assertThat(call(request[0], request[1], null, request[2]).statusCode()).isEqualTo(401);
            assertThat(call(request[0], request[1], "user.manage:F", request[2]).statusCode()).isEqualTo(403);
        }
    }

    @Test
    void activeSessionsDoNotOverlapAndARemovedStartTimeComesBack() throws Exception {
        HttpResponse<String> added = addSession(1, "08:00", "12:00");
        assertThat(added.statusCode()).isEqualTo(201);
        long id = json.readTree(added.body()).get("id").asLong();
        assertThat(addSession(1, "08:00", "09:00").statusCode()).isEqualTo(409);
        assertThat(addSession(1, "11:00", "13:00").statusCode()).isEqualTo(409);
        assertThat(addSession(1, "07:00", "08:01").statusCode()).isEqualTo(409);
        assertThat(addSession(1, "12:00", "13:00").statusCode()).isEqualTo(201);
        assertThat(addSession(2, "08:00", "12:00").statusCode()).isEqualTo(201);

        assertThat(call("DELETE", "/sessions/" + id, GRANT, null).statusCode()).isEqualTo(204);
        assertThat(call("DELETE", "/sessions/" + id, GRANT, null).statusCode()).isEqualTo(204);
        assertThat(jdbc.queryForObject("SELECT active FROM opd.schedule WHERE id = ?", Boolean.class, id)).isFalse();

        JsonNode again = json.readTree(addSession(1, "08:00", "10:00").body());
        assertThat(again.get("id").asLong()).isEqualTo(id);
        assertThat(again.get("end").asString()).startsWith("10:00");

        assertThat(jdbc.queryForList("SELECT action FROM audit.audit_event WHERE entity = 'schedule' "
                + "AND entity_id = ? ORDER BY id", String.class, String.valueOf(id)))
            .containsExactly("SCHEDULE_ADDED", "SCHEDULE_REMOVED", "SCHEDULE_ADDED");
    }

    /** Holds the doctor's row until both requests are waiting, so they overlap for certain. */
    @Test
    void twoOverlappingSessionsSavedAtOnceGiveOneSession() throws Exception {
        CompletableFuture<Integer> first;
        CompletableFuture<Integer> second;
        try (Connection holder = jdbc.getDataSource().getConnection();
                Statement statement = holder.createStatement()) {
            holder.setAutoCommit(false);
            statement.execute("SELECT id FROM opd.doctor_profile WHERE id = " + doctor + " FOR UPDATE");
            first = CompletableFuture.supplyAsync(() -> statusOfAdding("08:00", "12:00"));
            second = CompletableFuture.supplyAsync(() -> statusOfAdding("09:00", "13:00"));
            Instant deadline = Instant.now().plusSeconds(10);
            while (jdbc.queryForObject("SELECT count(*) FROM pg_stat_activity WHERE datname = current_database() "
                    + "AND wait_event_type = 'Lock'", Integer.class) < 2) {
                assertThat(Instant.now()).as("both requests waiting").isBefore(deadline);
                Thread.sleep(20);
            }
            holder.commit();
        }

        assertThat(List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
            .containsExactlyInAnyOrder(201, 409);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM opd.schedule WHERE active AND doctor_id = ?",
            Integer.class, doctor)).isEqualTo(1);
    }

    private int statusOfAdding(String start, String end) {
        try {
            return addSession(1, start, end).statusCode();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void cancelledLeaveIsKeptAndNoLongerCounts() throws Exception {
        assertThat(addSession(today().getDayOfWeek().getValue(), "00:00", "23:59").statusCode()).isEqualTo(201);
        LocalDate later = today().plusDays(7);
        long id = json.readTree(addLeave(today(), later).body()).get("id").asLong();
        assertThat(slots(later)).isEmpty();
        assertThat(onDuty()).isFalse();

        assertThat(call("DELETE", "/leave/" + id, GRANT, null).statusCode()).isEqualTo(204);
        assertThat(call("DELETE", "/leave/" + id, GRANT, null).statusCode()).isEqualTo(204);

        assertThat(slots(later)).isNotEmpty();
        assertThat(onDuty()).isTrue();
        assertThat(todayCell().get("onLeave").asBoolean()).isFalse();
        assertThat(week().get("upcomingLeave").toString()).doesNotContain("\"doctorId\":" + doctor + ",");
        JsonNode column = json.readTree(call("GET", "/appointments/calendar?date=" + later + "&view=DAY&doctorId=" + doctor,
            GRANT, null).body()).get("columns").get(0);
        assertThat(column.get("onLeave").asBoolean()).isFalse();
        assertThat(walkIns.offlineDoctors().doctors()).filteredOn(d -> d.doctorId() == doctor)
            .singleElement().satisfies(d -> assertThat(d.leave()).isEmpty());
        assertThat(jdbc.queryForObject("SELECT cancelled_at IS NOT NULL FROM opd.leave WHERE id = ?", Boolean.class,
            id)).isTrue();
        assertThat(jdbc.queryForList("SELECT action FROM audit.audit_event WHERE entity = 'leave' "
            + "AND entity_id = ? ORDER BY id", String.class, String.valueOf(id)))
            .containsExactly("LEAVE_ADDED", "LEAVE_CANCELLED");
    }

    @Test
    void leaveThatHasEndedOrDoesNotExistIsNotCancelled() throws Exception {
        long ended = jdbc.queryForObject("INSERT INTO opd.leave (doctor_id, from_date, to_date, reason) "
            + "VALUES (?, ?, ?, 'it') RETURNING id", Long.class, doctor, today().minusDays(2), today().minusDays(1));

        assertThat(call("DELETE", "/leave/" + ended, GRANT, null).statusCode()).isEqualTo(400);
        assertThat(call("DELETE", "/leave/" + Long.MAX_VALUE, GRANT, null).statusCode()).isEqualTo(404);
        assertThat(jdbc.queryForObject("SELECT cancelled_at IS NULL FROM opd.leave WHERE id = ?", Boolean.class,
            ended)).isTrue();
    }

    private boolean onDuty() throws Exception {
        return find(json.readTree(call("GET", "/doctors", GRANT, null).body()), "doctorId", doctor).get("onDuty")
            .asBoolean();
    }

    @Test
    void badSessionsAndLeaveAreRefused() throws Exception {
        assertThat(addSession(0, "08:00", "09:00").statusCode()).isEqualTo(400);
        assertThat(addSession(8, "08:00", "09:00").statusCode()).isEqualTo(400);
        assertThat(addSession(1, "09:00", "09:00").statusCode()).isEqualTo(400);
        assertThat(call("POST", "/doctors/" + doctor + "/sessions", GRANT, "{}").statusCode()).isEqualTo(400);
        assertThat(call("POST", "/doctors/" + Long.MAX_VALUE + "/sessions", GRANT,
            "{\"weekday\":1,\"start\":\"08:00\",\"end\":\"09:00\"}").statusCode()).isEqualTo(404);
        assertThat(call("DELETE", "/sessions/" + Long.MAX_VALUE, GRANT, null).statusCode()).isEqualTo(404);

        assertThat(addLeave(today().minusDays(1), today()).statusCode()).isEqualTo(400);
        assertThat(addLeave(today().plusDays(2), today().plusDays(1)).statusCode()).isEqualTo(400);
        for (String reason : new String[] {" ", "x".repeat(501), "a\\u0000b"}) {
            assertThat(call("POST", "/doctors/" + doctor + "/leave", GRANT, "{\"from\":\"" + today()
                + "\",\"to\":\"" + today() + "\",\"reason\":\"" + reason + "\"}").statusCode()).isEqualTo(400);
        }
        assertThat(call("POST", "/doctors/" + Long.MAX_VALUE + "/leave", GRANT, "{\"from\":\"" + today()
            + "\",\"to\":\"" + today() + "\",\"reason\":\"it\"}").statusCode()).isEqualTo(404);
    }

    @Test
    void leaveCountsTheBookedAppointmentsItClashesWith() throws Exception {
        LocalDate day = today().plusDays(10);
        appointment(today(), "23:59", "BOOKED");
        appointment(day, "09:00", "BOOKED");
        appointment(day, "10:00", "CANCELLED");
        appointment(day, "11:00", "ARRIVED");
        appointment(day.plusDays(1), "09:00", "BOOKED");

        HttpResponse<String> added = addLeave(today(), day);
        assertThat(added.statusCode()).isEqualTo(201);
        JsonNode result = json.readTree(added.body());
        assertThat(result.get("toMove").asInt()).isEqualTo(2);
        long id = result.get("id").asLong();

        JsonNode listed = find(week().get("upcomingLeave"), "id", id);
        assertThat(listed.get("toMove").asInt()).isEqualTo(2);
        assertThat(listed.get("doctorName").asString()).isEqualTo("Test");
        assertThat(listed.get("reason").asString()).isEqualTo("Conference");
        assertThat(todayCell().get("onLeave").asBoolean()).isTrue();
        assertThat(jdbc.queryForObject("SELECT details::text FROM audit.audit_event WHERE entity = 'leave' "
            + "AND entity_id = ?", String.class, String.valueOf(id))).doesNotContain("Conference");
    }

    @Test
    void theWeekShowsSessionsAndTodaysBookingsOfActiveDoctors() throws Exception {
        long inactive = OpdFixtures.doctor(jdbc, false);
        addSession(today().getDayOfWeek().getValue(), "08:00", "12:00");
        appointment(today(), "08:00", "BOOKED");
        appointment(today(), "08:10", "NO_SHOW");
        appointment(today(), "08:20", "CANCELLED");

        JsonNode week = week();
        assertThat(week.get("today").asString()).isEqualTo(today().toString());
        assertThat(week.get("weekStart").asString())
            .isEqualTo(today().minusDays(today().getDayOfWeek().getValue() - 1L).toString());
        assertThat(week.get("doctors")).noneMatch(d -> d.get("doctorId").asLong() == inactive);
        assertThat(find(week.get("doctors"), "doctorId", doctor).get("days")).hasSize(7);
        JsonNode cell = todayCell();
        assertThat(cell.get("date").asString()).isEqualTo(today().toString());
        assertThat(cell.get("booked").asInt()).isEqualTo(2);
        assertThat(cell.get("onLeave").asBoolean()).isFalse();
        assertThat(cell.get("sessions")).hasSize(1);
        assertThat(cell.get("sessions").get(0).get("start").asString()).startsWith("08:00");
    }

    @Test
    void slotsSkipTakenTimesLeaveAndInactiveDoctors() throws Exception {
        LocalDate day = today().plusDays(7);
        addSession(day.getDayOfWeek().getValue(), "08:00", "09:00");
        addSession(day.getDayOfWeek().getValue(), "14:00", "14:25");
        appointment(day, "08:10", "BOOKED");
        appointment(day, "08:20", "CANCELLED");
        appointment(day, "08:30", "NO_SHOW");
        appointment(day, "08:45", "ARRIVED");

        assertThat(slots(day)).containsExactly("08:00", "08:20", "08:30", "08:50", "14:00", "14:10");
        assertThat(slots(day.plusDays(1))).isEmpty();
        assertThat(slots(day.minusDays(14))).isEmpty();

        TestSettings.set(jdbc, settings, SettingKeys.LIMITS_TOKEN_SLOT, "20");
        assertThat(slots(day)).containsExactly("08:20", "14:00");

        jdbc.update("UPDATE opd.doctor_profile SET active = false WHERE id = ?", doctor);
        assertThat(slots(day)).isEmpty();
        jdbc.update("UPDATE opd.doctor_profile SET active = true WHERE id = ?", doctor);
        addLeave(day, day);
        assertThat(slots(day)).isEmpty();
    }

    @Test
    void todaysPastTimesAreNotOfferedAndAnUnsetSlotLengthIsRefused() throws Exception {
        addSession(today().getDayOfWeek().getValue(), "00:00", "23:59");
        LocalTime before = LocalTime.now(NumberSequenceService.HOSPITAL_ZONE);
        assertThat(slots(today())).allMatch(slot -> LocalTime.parse(slot).isAfter(before));

        TestSettings.set(jdbc, settings, SettingKeys.LIMITS_TOKEN_SLOT, null);
        assertThat(call("GET", "/doctors/" + doctor + "/slots?date=" + today(), GRANT, null).statusCode())
            .isEqualTo(400);
        assertThat(call("GET", "/doctors/" + Long.MAX_VALUE + "/slots?date=" + today(), GRANT, null).statusCode())
            .isEqualTo(404);
    }
}
