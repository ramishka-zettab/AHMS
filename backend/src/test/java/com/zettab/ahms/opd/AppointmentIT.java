package com.zettab.ahms.opd;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.numbering.NumberSequenceService;
import com.zettab.ahms.support.PostgresIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** AHMS-96: booking, moving, cancelling and no-show, the calendar, and check-in of a booked patient (SC4). */
class AppointmentIT extends PostgresIntegrationTest {

    private static final String GRANT = "appointment.manage:F";

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    VisitService visits;

    @Autowired
    DataSource dataSource;

    private final ObjectMapper json = new ObjectMapper();
    private long doctor;
    private long patient;
    /** A day ahead, so that no slot of it is in the past. */
    private final LocalDate tomorrow = today().plusDays(1);

    @BeforeEach
    void setUp() {
        doctor = OpdFixtures.doctor(jdbc, true);
        patient = OpdFixtures.patient(jdbc, "PAYING", "ACTIVE");
        for (int weekday = 1; weekday <= 7; weekday++) {
            jdbc.update("INSERT INTO opd.schedule (doctor_id, weekday, start_time, end_time) VALUES (?, ?, "
                + "TIME '09:00', TIME '09:30')", doctor, weekday);
        }
    }

    @AfterEach
    void removeRows() {
        // Visits are never deleted, so a checked-in appointment stays; the doctor goes off duty instead.
        jdbc.update("DELETE FROM opd.appointment a WHERE doctor_id = ? AND NOT EXISTS "
            + "(SELECT 1 FROM opd.visit v WHERE v.appointment_id = a.id)", doctor);
        jdbc.update("UPDATE opd.doctor_profile SET active = false WHERE id = ?", doctor);
        jdbc.update("DELETE FROM opd.leave WHERE doctor_id = ?", doctor);
        jdbc.update("DELETE FROM opd.schedule WHERE doctor_id = ?", doctor);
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

    private String booking(LocalDate date, String time, String extra) {
        return "{\"patientId\":" + patient + ",\"doctorId\":" + doctor + ",\"date\":\"" + date
            + "\",\"time\":\"" + time + "\"" + extra + "}";
    }

    private HttpResponse<String> book(LocalDate date, String time) throws Exception {
        return call("POST", "/appointments", GRANT, booking(date, time, ""));
    }

    private long booked(LocalDate date, String time) throws Exception {
        HttpResponse<String> response = book(date, time);
        assertThat(response.statusCode()).isEqualTo(201);
        return json.readTree(response.body()).get("id").asLong();
    }

    /** An appointment put straight into the table, for days the API would not book. */
    private long stored(LocalDate day, String time) {
        return jdbc.queryForObject("INSERT INTO opd.appointment (patient_id, doctor_id, starts_at, created_by) "
                + "VALUES (?, ?, ?, 'it') RETURNING id", Long.class, patient, doctor,
            Timestamp.from(day.atTime(LocalTime.parse(time)).atZone(NumberSequenceService.HOSPITAL_ZONE)
                .toInstant()));
    }

    private String status(long id) {
        return jdbc.queryForObject("SELECT status FROM opd.appointment WHERE id = ?", String.class, id);
    }

    private List<String> audit(long id) {
        return jdbc.queryForList("SELECT action FROM audit.audit_event WHERE entity = 'appointment' "
            + "AND entity_id = ? ORDER BY id", String.class, String.valueOf(id));
    }

    private JsonNode column(String query, LocalDate date) throws Exception {
        HttpResponse<String> response = call("GET", "/appointments/calendar?" + query, GRANT, null);
        assertThat(response.statusCode()).isEqualTo(200);
        for (JsonNode column : json.readTree(response.body()).get("columns")) {
            if (column.get("doctorId").asLong() == doctor && column.get("date").asString().equals(date.toString())) {
                return column;
            }
        }
        throw new AssertionError("no column for " + date);
    }

    private static List<String> times(JsonNode list) {
        List<String> times = new ArrayList<>();
        list.forEach(node -> times.add(node.asString().substring(0, 5)));
        return times;
    }

    private static String cancel(String code) {
        return "{\"reasonCode\":\"" + code + "\"}";
    }

    @Test
    void notSignedInIs401AndAnotherKeyIs403() throws Exception {
        String[][] requests = {
            {"GET", "/appointments/calendar?date=" + tomorrow, null},
            {"POST", "/appointments", booking(tomorrow, "09:00", "")},
            {"PUT", "/appointments/1/time",
                "{\"doctorId\":" + doctor + ",\"date\":\"" + tomorrow + "\",\"time\":\"09:00\"}"},
            {"POST", "/appointments/1/cancel", cancel("OTHER")},
            {"POST", "/appointments/1/no-show", null},
        };
        for (String[] request : requests) {
            assertThat(call(request[0], request[1], null, request[2]).statusCode()).isEqualTo(401);
            assertThat(call(request[0], request[1], "patient.view:F", request[2]).statusCode()).isEqualTo(403);
        }
    }

    @Test
    void aBookingTakesTheSlotAndIsAudited() throws Exception {
        long id = booked(tomorrow, "09:10");

        assertThat(status(id)).isEqualTo("BOOKED");
        assertThat(audit(id)).containsExactly("APPOINTMENT_BOOKED");
        JsonNode column = column("date=" + tomorrow, tomorrow);
        assertThat(times(column.get("freeSlots"))).containsExactly("09:00", "09:20");
        JsonNode entry = column.get("appointments").get(0);
        assertThat(entry.get("id").asLong()).isEqualTo(id);
        assertThat(entry.get("time").asString()).startsWith("09:10");
        assertThat(entry.get("patientName").asString()).isEqualTo("Visit Test");
        assertThat(entry.get("visitType").asString()).isEqualTo("PAYING");
    }

    @Test
    void onlyAFreeSlotCanBeBooked() throws Exception {
        booked(tomorrow, "09:00");

        for (HttpResponse<String> refused : List.of(book(tomorrow, "09:00"), book(tomorrow, "09:05"),
                book(tomorrow, "11:00"), book(today().minusDays(1), "09:00"))) {
            assertThat(refused.statusCode()).isEqualTo(400);
            assertThat(refused.body()).contains("\"time\"");
        }
        jdbc.update("INSERT INTO opd.leave (doctor_id, from_date, to_date, reason) VALUES (?, ?, ?, 'it')",
            doctor, java.sql.Date.valueOf(tomorrow), java.sql.Date.valueOf(tomorrow));
        assertThat(book(tomorrow, "09:20").statusCode()).isEqualTo(400);
    }

    /** Another computer holds the doctor while it books 09:00: this booking waits, then finds the slot taken. */
    @Test
    void twoComputersCannotTakeOneSlot() throws Exception {
        try (Connection other = dataSource.getConnection()) {
            other.setAutoCommit(false);
            try (var statement = other.createStatement()) {
                statement.execute("SELECT id FROM opd.doctor_profile WHERE id = " + doctor + " FOR NO KEY UPDATE");
                statement.execute("INSERT INTO opd.appointment (patient_id, doctor_id, starts_at, created_by) "
                    + "VALUES (" + patient + ", " + doctor + ", (DATE '" + tomorrow + "' + TIME '09:00') "
                    + "AT TIME ZONE 'Asia/Colombo', 'it')");
            }
            CompletableFuture<HttpResponse<String>> booking = CompletableFuture.supplyAsync(() -> {
                try {
                    return book(tomorrow, "09:00");
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            });
            Thread.sleep(1_000);
            assertThat(booking).isNotDone();
            other.commit();

            assertThat(booking.get(10, TimeUnit.SECONDS).statusCode()).isEqualTo(400);
        }
    }

    @Test
    void anInactiveDoctorChosenInTheFilterKeepsTheName() throws Exception {
        jdbc.update("UPDATE opd.doctor_profile SET active = false WHERE id = ?", doctor);

        HttpResponse<String> response = call("GET", "/appointments/calendar?doctorId=" + doctor + "&date="
            + tomorrow, GRANT, null);

        List<Long> named = new ArrayList<>();
        json.readTree(response.body()).get("doctors").forEach(d -> named.add(d.get("doctorId").asLong()));
        assertThat(named).contains(doctor);
    }

    @Test
    void anUnknownPatientIsRefused() throws Exception {
        patient = OpdFixtures.patient(jdbc, "PAYING", "INACTIVE");

        HttpResponse<String> response = book(tomorrow, "09:00");

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("patientId");
    }

    @Test
    void anotherVisitTypeNeedsAReason() throws Exception {
        String type = ",\"visitType\":\"NON_PAYING\"";

        HttpResponse<String> refused = call("POST", "/appointments", GRANT, booking(tomorrow, "09:00", type));
        assertThat(refused.statusCode()).isEqualTo(400);
        assertThat(refused.body()).contains("typeReason");

        assertThat(call("POST", "/appointments", GRANT, booking(tomorrow, "09:00",
            type + ",\"typeReason\":\"Staff relative\"")).statusCode()).isEqualTo(201);
        assertThat(column("date=" + tomorrow, tomorrow).get("appointments").get(0).get("visitType").asString())
            .isEqualTo("NON_PAYING");
    }

    @Test
    void reschedulingMovesTheAppointmentToAFreeSlot() throws Exception {
        long id = booked(tomorrow, "09:00");
        booked(tomorrow, "09:10");
        String move = "{\"doctorId\":" + doctor + ",\"date\":\"" + tomorrow + "\",\"time\":\"%s\"}";

        assertThat(call("PUT", "/appointments/" + id + "/time", GRANT, move.formatted("09:10")).statusCode())
            .isEqualTo(400);
        assertThat(call("PUT", "/appointments/" + id + "/time", GRANT, move.formatted("09:20")).statusCode())
            .isEqualTo(204);

        assertThat(status(id)).isEqualTo("BOOKED");
        assertThat(audit(id)).containsExactly("APPOINTMENT_BOOKED", "APPOINTMENT_RESCHEDULED");
        assertThat(times(column("date=" + tomorrow, tomorrow).get("freeSlots"))).containsExactly("09:00");
    }

    @Test
    void cancellingNeedsAReasonFromTheListAndFreesTheSlot() throws Exception {
        long id = booked(tomorrow, "09:00");

        HttpResponse<String> unknown = call("POST", "/appointments/" + id + "/cancel", GRANT, cancel("NOPE"));
        assertThat(unknown.statusCode()).isEqualTo(400);
        assertThat(unknown.body()).contains("reasonCode");
        assertThat(call("POST", "/appointments/" + id + "/cancel", GRANT, cancel("PATIENT_REQUEST")).statusCode())
            .isEqualTo(204);

        assertThat(status(id)).isEqualTo("CANCELLED");
        assertThat(audit(id)).containsExactly("APPOINTMENT_BOOKED", "APPOINTMENT_CANCELLED");
        assertThat(times(column("date=" + tomorrow, tomorrow).get("freeSlots"))).contains("09:00");
    }

    @Test
    void onlyABookedAppointmentCanChange() throws Exception {
        long id = booked(tomorrow, "09:00");
        call("POST", "/appointments/" + id + "/cancel", GRANT, cancel("OTHER"));

        assertThat(call("POST", "/appointments/" + id + "/cancel", GRANT, cancel("OTHER")).statusCode())
            .isEqualTo(409);
        assertThat(call("PUT", "/appointments/" + id + "/time", GRANT, "{\"doctorId\":" + doctor
            + ",\"date\":\"" + tomorrow + "\",\"time\":\"09:20\"}").statusCode()).isEqualTo(409);
        assertThat(call("POST", "/appointments/999999999/cancel", GRANT, cancel("OTHER")).statusCode())
            .isEqualTo(404);
    }

    @Test
    void noShowIsForTodaysAppointmentOnly() throws Exception {
        long later = booked(tomorrow, "09:00");
        long now = stored(today(), "00:00");

        assertThat(call("POST", "/appointments/" + later + "/no-show", GRANT, null).statusCode()).isEqualTo(409);
        assertThat(call("POST", "/appointments/" + now + "/no-show", GRANT, null).statusCode()).isEqualTo(204);

        assertThat(status(now)).isEqualTo("NO_SHOW");
        assertThat(audit(now)).containsExactly("APPOINTMENT_NO_SHOW");
    }

    /** SC4: book an appointment and create a visit, with the type chosen at booking. */
    @Test
    void aBookedPatientChecksInToAVisitAndAToken() throws Exception {
        long id = stored(today(), "23:50");
        jdbc.update("UPDATE opd.appointment SET visit_type = 'NON_PAYING', type_change_reason = 'it' WHERE id = ?",
            id);

        HttpResponse<String> response = call("POST", "/queue/appointments/" + id + "/check-in", GRANT, null);

        assertThat(response.statusCode()).isEqualTo(201);
        assertThat(json.readTree(response.body()).get("tokenNo").asString()).startsWith("A-");
        assertThat(status(id)).isEqualTo("ARRIVED");
        assertThat(audit(id)).containsExactly("APPOINTMENT_ARRIVED");
        assertThat(jdbc.queryForObject("SELECT visit_type FROM opd.visit WHERE appointment_id = ?", String.class, id))
            .isEqualTo("NON_PAYING");

        visits.complete(jdbc.queryForObject("SELECT id FROM opd.visit WHERE appointment_id = ?", Long.class, id),
            "it");

        assertThat(status(id)).isEqualTo("COMPLETED");
        assertThat(audit(id)).containsExactly("APPOINTMENT_ARRIVED", "APPOINTMENT_COMPLETED");
    }

    @Test
    void theWeekViewShowsOneDoctorFromMondayToSunday() throws Exception {
        LocalDate monday = tomorrow.minusDays(tomorrow.getDayOfWeek().getValue() - 1L);

        HttpResponse<String> response = call("GET", "/appointments/calendar?view=WEEK&doctorId=" + doctor
            + "&date=" + tomorrow, GRANT, null);

        JsonNode columns = json.readTree(response.body()).get("columns");
        assertThat(columns.size()).isEqualTo(7);
        assertThat(columns.get(0).get("date").asString()).isEqualTo(monday.toString());
        assertThat(columns.get(6).get("date").asString()).isEqualTo(monday.plusDays(6).toString());
        assertThat(call("GET", "/appointments/calendar?view=WEEK&date=" + tomorrow, GRANT, null).statusCode())
            .isEqualTo(400);
    }
}
