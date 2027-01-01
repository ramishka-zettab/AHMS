package com.zettab.ahms.prescription;

import static com.zettab.ahms.prescription.PrescriptionFixtures.medicine;
import static com.zettab.ahms.prescription.PrescriptionFixtures.paper;
import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.numbering.NumberSequenceService;
import com.zettab.ahms.support.PostgresIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** AHMS-116: the prescription endpoints, with synthetic data only. */
class PrescriptionIT extends PostgresIntegrationTest {

    private static final String PATH = "/api/v1/prescriptions";
    private static final String PHARMACIST = "prescription.enter:F,prescription.verify:F,pharmacy.dispense:F";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    private final HttpClient http = HttpClient.newHttpClient();
    private String user;
    private long doctor;
    private long patient;
    private long visit;
    private long item;

    @BeforeEach
    void setUp() {
        user = String.valueOf(PrescriptionFixtures.user(jdbc));
        doctor = PrescriptionFixtures.doctor(jdbc, true);
        patient = PrescriptionFixtures.patient(jdbc);
        visit = PrescriptionFixtures.visit(jdbc, patient, doctor, today());
        item = medicine(jdbc, false);
    }

    private static LocalDate today() {
        return LocalDate.now(NumberSequenceService.HOSPITAL_ZONE);
    }

    private HttpRequest request(String method, String path, String grants, Object body) {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + PATH + path))
            .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        if (grants != null) {
            request.header("X-Test-User", user).header("X-Test-Grants", grants);
        }
        return request.build();
    }

    private HttpResponse<String> send(String method, String path, String grants, Object body) throws Exception {
        return http.send(request(method, path, grants, body), HttpResponse.BodyHandlers.ofString());
    }

    private static Map<String, Object> line(long itemId) {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("itemId", itemId);
        line.put("dose", "10 g secretdose");
        line.put("days", 5);
        line.put("qty", 50);
        return line;
    }

    private Map<String, Object> prescription(String paperNo) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("entryKey", UUID.randomUUID().toString());
        body.put("visitId", visit);
        body.put("doctorId", doctor);
        body.put("paperNo", paperNo);
        body.put("noPaperNumber", paperNo == null);
        body.put("checked", true);
        body.put("lines", List.of(line(item)));
        return body;
    }

    private JsonNode saved(Map<String, Object> body) throws Exception {
        HttpResponse<String> response = send("POST", "", PHARMACIST, body);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return JSON.readTree(response.body());
    }

    /** The field issues of a 400, as {@code field messageKey}. */
    private List<String> issues(Map<String, Object> body) throws Exception {
        HttpResponse<String> response = send("POST", "", PHARMACIST, body);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
        List<String> issues = new ArrayList<>();
        JSON.readTree(response.body()).get("fieldErrors").forEach(
            e -> issues.add(e.get("field").asString() + " " + e.get("messageKey").asString()));
        return issues;
    }

    private long prescriptions() {
        return jdbc.queryForObject("SELECT count(*) FROM clinical.prescription WHERE patient_id = ?", Long.class,
            patient);
    }

    private List<String> audit(String entity, long id) {
        return jdbc.queryForList("SELECT action || ' ' || coalesce(details::text, '') FROM audit.audit_event "
            + "WHERE entity = ? AND entity_id = ? ORDER BY id", String.class, entity, String.valueOf(id));
    }

    /** Stock is kept to 3 decimals, so such a line could be saved but never dispensed. */
    @Test
    void aQuantityThatStockCannotHoldInItsBaseUnitIsRefused() throws Exception {
        String unit = "IT_" + PrescriptionFixtures.unique();
        jdbc.update("INSERT INTO pharmacy.unit (code) VALUES (?)", unit);
        jdbc.update("INSERT INTO pharmacy.item_unit_conversion (item_id, unit_code, factor_to_base) "
            + "VALUES (?, ?, 2.5)", item, unit);
        jdbc.update("UPDATE pharmacy.item SET dispensed_unit_code = ? WHERE id = ?", unit, item);
        Map<String, Object> body = prescription(null);
        Map<String, Object> line = line(item);
        line.put("qty", 0.125);
        body.put("lines", List.of(line));

        assertThat(issues(body)).containsExactly("lines[0].qty validation.Digits");
        assertThat(prescriptions()).isZero();
    }

    @Test
    void everyEndpointNeedsSignInAndItsFullPermission() throws Exception {
        long id = saved(prescription(null)).get("id").asLong();
        record Call(String method, String path, String key, Object body) {
        }
        List<Call> calls = List.of(
            new Call("GET", "/entry-data", "prescription.enter", null),
            new Call("POST", "/visit-lookup", "prescription.enter", Map.of("pid", "X")),
            new Call("POST", "", "prescription.enter", prescription(null)),
            new Call("GET", "/queue", "pharmacy.dispense", null),
            new Call("GET", "/" + id, "pharmacy.dispense", null),
            new Call("POST", "/" + id + "/entered-in-error", "prescription.verify", Map.of("reason", "x")));
        for (Call call : calls) {
            String others = PHARMACIST.replace(call.key() + ":F", "patient.view:F");
            assertThat(send(call.method(), call.path(), null, call.body()).statusCode()).as(call.path())
                .isEqualTo(401);
            assertThat(send(call.method(), call.path(), others, call.body()).statusCode()).as(call.path())
                .isEqualTo(403);
            assertThat(send(call.method(), call.path(), PHARMACIST.replace(call.key() + ":F", call.key() + ":L"),
                call.body()).statusCode()).as(call.path()).isEqualTo(403);
        }
        assertThat(prescriptions()).isEqualTo(1);
    }

    @Test
    void savingNeedsAFullVerifyGrantToo() throws Exception {
        for (String grants : new String[] {"prescription.enter:F", "prescription.enter:F,prescription.verify:L"}) {
            assertThat(send("POST", "", grants, prescription(null)).statusCode()).isEqualTo(403);
        }
        assertThat(prescriptions()).isZero();
    }

    @Test
    void aSavedPrescriptionTakesThePatientFromTheVisitAndGetsAnRxNumber() throws Exception {
        String paperNo = paper(jdbc);
        JsonNode result = saved(prescription(" " + paperNo.toLowerCase().replace("-", "") + " "));

        assertThat(result.get("rxNo").asString()).matches("RX-\\d{6}");
        assertThat(result.get("paperNo").asString()).isEqualTo(paperNo);
        Map<String, Object> row = jdbc.queryForMap("SELECT patient_id, visit_id, doctor_id, status, entered_by, "
            + "checked_by, event_at, entered_at, checked_at FROM clinical.prescription WHERE id = ?",
            result.get("id").asLong());
        assertThat(row).containsEntry("patient_id", patient).containsEntry("visit_id", visit)
            .containsEntry("doctor_id", doctor).containsEntry("status", "CHECKED").containsEntry("entered_by", user)
            .containsEntry("checked_by", user);
        assertThat(row.get("event_at")).isNotNull().isEqualTo(row.get("checked_at"));
        assertThat(jdbc.queryForMap("SELECT line_no, item_id, dose, frequency_code, when_code, route, days, "
            + "qty::text AS qty, unit_code FROM clinical.prescription_line WHERE prescription_id = ?",
            result.get("id").asLong())).containsEntry("line_no", 1).containsEntry("item_id", item)
            .containsEntry("dose", "10 g secretdose").containsEntry("route", "ORAL").containsEntry("days", 5)
            .containsEntry("qty", "50.000").containsEntry("unit_code", "G");
    }

    @Test
    void theRouteIsDecidedOnTheServer() throws Exception {
        Map<String, Object> external = line(item);
        external.put("whenCode", "EXTERNAL_ONLY");
        external.put("frequencyCode", "TWICE_DAILY");
        external.put("route", "ORAL");
        Map<String, Object> body = prescription(null);
        body.put("lines", List.of(external, line(medicine(jdbc, true)), line(item)));

        long id = saved(body).get("id").asLong();

        assertThat(jdbc.queryForList("SELECT route FROM clinical.prescription_line WHERE prescription_id = ? "
            + "ORDER BY line_no", String.class, id)).containsExactly("EXTERNAL", "EXTERNAL", "ORAL");
    }

    @Test
    void requiredFieldsAndTheTickedCheckAreEnforced() throws Exception {
        Map<String, Object> empty = new LinkedHashMap<>();
        empty.put("lines", List.of());
        assertThat(issues(empty)).extracting(i -> i.split(" ")[0])
            .contains("entryKey", "doctorId", "checked", "lines");

        Map<String, Object> unchecked = prescription(null);
        unchecked.put("checked", false);
        assertThat(issues(unchecked)).containsExactly("checked validation.AssertTrue");

        Map<String, Object> noVisit = prescription(null);
        noVisit.remove("visitId");
        assertThat(issues(noVisit)).containsExactly("visitId validation.NotNull");

        Map<String, Object> blankLine = line(item);
        blankLine.put("dose", "  ");
        blankLine.put("days", 1.5);
        blankLine.put("qty", 0.0001);
        blankLine.remove("itemId");
        Map<String, Object> body = prescription(null);
        body.put("lines", List.of(blankLine));
        assertThat(issues(body)).extracting(i -> i.split(" ")[0])
            .contains("lines[0].dose", "lines[0].days", "lines[0].qty", "lines[0].itemId");

        Map<String, Object> many = prescription(null);
        many.put("lines", java.util.Collections.nCopies(51, line(item)));
        assertThat(issues(many)).containsExactly("lines validation.Size");
        assertThat(prescriptions()).isZero();
    }

    @Test
    void unknownReferencesAreFieldErrors() throws Exception {
        Map<String, Object> badLine = line(-1);
        badLine.put("frequencyCode", "HOURLY");
        badLine.put("whenCode", "NEVER");
        Map<String, Object> body = prescription(null);
        body.put("doctorId", -1);
        body.put("lines", List.of(badLine));
        assertThat(issues(body)).containsExactlyInAnyOrder("doctorId validation.Unknown",
            "lines[0].itemId validation.Unknown", "lines[0].frequencyCode validation.Unknown",
            "lines[0].whenCode validation.Unknown");

        Map<String, Object> noVisit = prescription(null);
        noVisit.put("visitId", -1);
        assertThat(issues(noVisit)).containsExactly("visitId validation.Unknown");
    }

    @Test
    void anInactiveDoctorAndMedicineAreAccepted() throws Exception {
        jdbc.update("UPDATE opd.doctor_profile SET active = false WHERE id = ?", doctor);
        jdbc.update("UPDATE pharmacy.item SET active = false WHERE id = ?", item);

        saved(prescription(null));
    }

    @Test
    void thePaperNumberIsGivenOrDeclaredMissing() throws Exception {
        Map<String, Object> blank = prescription(null);
        blank.put("noPaperNumber", false);
        blank.put("paperNo", " ");
        assertThat(issues(blank)).containsExactly("paperNo validation.NotBlank");

        assertThat(issues(prescription("12"))).containsExactly("paperNo validation.invalid");

        Map<String, Object> both = prescription(paper(jdbc));
        both.put("noPaperNumber", true);
        assertThat(issues(both)).containsExactly("paperNo validation.invalid");

        JsonNode none = saved(prescription(null));
        assertThat(none.get("paperNo").isNull()).isTrue();
    }

    @Test
    void aPaperNumberIsUsedOnceHoweverItIsTyped() throws Exception {
        String paperNo = paper(jdbc);
        saved(prescription(paperNo));

        assertThat(issues(prescription(paperNo.substring(2))))
            .containsExactly("paperNo validation.duplicatePaperNo");
        assertThat(prescriptions()).isEqualTo(1);
    }

    @Test
    void parallelEntriesOfOnePaperNumberSaveOne() throws Exception {
        String paperNo = paper(jdbc);
        List<CompletableFuture<HttpResponse<String>>> calls = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            calls.add(http.sendAsync(request("POST", "", PHARMACIST, prescription(paperNo)),
                HttpResponse.BodyHandlers.ofString()));
        }

        assertThat(calls.stream().map(c -> c.join().statusCode()).sorted().toList())
            .containsExactly(201, 400, 400, 400, 400, 400);
        assertThat(prescriptions()).isEqualTo(1);
    }

    @Test
    void theSameEntryKeyReturnsTheSamePrescription() throws Exception {
        Map<String, Object> body = prescription(paper(jdbc));
        JsonNode first = saved(body);

        assertThat(saved(body)).isEqualTo(first);
        List<CompletableFuture<HttpResponse<String>>> calls = new ArrayList<>();
        Map<String, Object> again = prescription(paper(jdbc));
        for (int i = 0; i < 4; i++) {
            calls.add(http.sendAsync(request("POST", "", PHARMACIST, again), HttpResponse.BodyHandlers.ofString()));
        }
        assertThat(calls.stream().map(c -> c.join().body()).distinct()).hasSize(1);
        assertThat(prescriptions()).isEqualTo(2);
    }

    @Test
    void theQueueListsCheckedPrescriptionsOldestFirst() throws Exception {
        long first = saved(prescription(paper(jdbc))).get("id").asLong();
        long second = saved(prescription(null)).get("id").asLong();
        long wrong = saved(prescription(null)).get("id").asLong();
        send("POST", "/" + wrong + "/entered-in-error", PHARMACIST, Map.of("reason", "typed twice"));

        List<Long> ids = new ArrayList<>();
        JsonNode mine = null;
        for (int page = 0; ; page++) {
            JsonNode result = JSON.readTree(
                send("GET", "/queue?size=100&page=" + page, PHARMACIST, null).body());
            for (JsonNode item : result.get("items")) {
                ids.add(item.get("id").asLong());
                if (item.get("id").asLong() == first) {
                    mine = item;
                }
            }
            if (page + 1 >= result.get("totalPages").asInt()) {
                break;
            }
        }

        assertThat(ids).containsSubsequence(first, second).doesNotContain(wrong);
        assertThat(mine.get("rxNo").asString()).startsWith("RX-");
        assertThat(mine.get("paperNo").asString()).startsWith("P-");
        assertThat(mine.get("tempNo").isNull()).isTrue();
        assertThat(mine.get("pid").asString()).isEqualTo(PrescriptionFixtures.pid(jdbc, patient));
        assertThat(mine.get("patientName").asString()).isEqualTo("Rx Patient");
        assertThat(mine.get("doctorName").asString()).isEqualTo("Test");
    }

    @Test
    void openingAPrescriptionShowsItsLinesAndIsAudited() throws Exception {
        long id = saved(prescription(null)).get("id").asLong();

        JsonNode view = JSON.readTree(send("GET", "/" + id, PHARMACIST, null).body());

        assertThat(view.get("status").asString()).isEqualTo("CHECKED");
        assertThat(view.get("lines").get(0).get("dose").asString()).isEqualTo("10 g secretdose");
        assertThat(view.get("lines").get(0).get("nameEn").asString()).startsWith("Rx T");
        assertThat(view.get("lines").get(0).get("unit").asString()).isEqualTo("G");
        assertThat(audit("prescription", id)).hasSize(2)
            .anyMatch(row -> row.startsWith("PRESCRIPTION_ENTERED ") && row.contains("RX-"))
            .anyMatch(row -> row.startsWith("PRESCRIPTION_VIEWED "))
            .noneMatch(row -> row.contains("secretdose"));
        assertThat(send("GET", "/999999999", PHARMACIST, null).statusCode()).isEqualTo(404);
    }

    @Test
    void enteredInErrorKeepsTheRecordAndFreesThePaperNumber() throws Exception {
        String paperNo = paper(jdbc);
        long id = saved(prescription(paperNo)).get("id").asLong();
        String path = "/" + id + "/entered-in-error";

        assertThat(send("POST", path, PHARMACIST, Map.of("reason", " ")).statusCode()).isEqualTo(400);
        assertThat(send("POST", path, PHARMACIST, Map.of("reason", "x".repeat(501))).statusCode()).isEqualTo(400);
        assertThat(send("POST", path, PHARMACIST, Map.of("reason", "secretreason")).statusCode()).isEqualTo(204);
        assertThat(send("POST", path, PHARMACIST, Map.of("reason", "again")).statusCode()).isEqualTo(409);
        assertThat(send("POST", "/999999999/entered-in-error", PHARMACIST, Map.of("reason", "x")).statusCode())
            .isEqualTo(404);

        assertThat(jdbc.queryForMap("SELECT status, error_reason, error_by FROM clinical.prescription WHERE id = ?",
            id)).containsEntry("status", "ENTERED_IN_ERROR").containsEntry("error_reason", "secretreason")
            .containsEntry("error_by", user);
        assertThat(audit("prescription", id))
            .anyMatch(row -> row.startsWith("PRESCRIPTION_ENTERED_IN_ERROR "))
            .noneMatch(row -> row.contains("secretreason"));
        saved(prescription(paperNo));
    }

    @Test
    void entryDataHoldsTodaysVisitsDoctorsMedicinesAndPaperNumbersButNoMoney() throws Exception {
        long earlier = PrescriptionFixtures.visit(jdbc, patient, doctor, today().minusDays(1));
        String paperNo = paper(jdbc);
        saved(prescription(paperNo));

        String body = send("GET", "/entry-data", "prescription.enter:F", null).body();
        JsonNode data = JSON.readTree(body);

        assertThat(data.get("date").asString()).isEqualTo(today().toString());
        List<Long> visits = new ArrayList<>();
        data.get("visits").forEach(v -> visits.add(v.get("visitId").asLong()));
        assertThat(visits).contains(visit).doesNotContain(earlier);
        assertThat(data.get("visits").get(0).propertyNames()).containsExactlyInAnyOrder("visitId", "visitNo",
            "tokenNo", "pid", "patientName", "doctorId");
        assertThat(data.get("doctors").get(0).propertyNames()).containsExactlyInAnyOrder("doctorId", "name", "title");
        assertThat(data.get("medicines").get(0).propertyNames()).containsExactlyInAnyOrder("itemId", "code",
            "nameEn", "nameSi", "nameTa", "unit", "externalOnly");
        assertThat(data.get("paperNos").toString()).contains(paperNo);
        assertThat(body).doesNotContain("22.22", "11.11", "NON_PAYING", "billing");
    }

    @Test
    void anExactPidFindsThePatientsLatestVisitsAndIsAudited() throws Exception {
        for (int day = 1; day <= 6; day++) {
            PrescriptionFixtures.visit(jdbc, patient, doctor, today().minusDays(day));
        }
        String pid = PrescriptionFixtures.pid(jdbc, patient);

        JsonNode found = JSON.readTree(
            send("POST", "/visit-lookup", PHARMACIST, Map.of("pid", " " + pid + " ")).body());

        assertThat(found.get("pid").asString()).isEqualTo(pid);
        assertThat(found.get("patientName").asString()).isEqualTo("Rx Patient");
        assertThat(found.get("visits")).hasSize(5);
        assertThat(found.get("visits").get(0).get("visitId").asLong()).isEqualTo(visit);
        assertThat(found.get("visits").get(0).get("date").asString()).isEqualTo(today().toString());
        assertThat(found.get("visits").get(0).get("doctorId").asLong()).isEqualTo(doctor);
        assertThat(audit("patient", patient)).anyMatch(row -> row.startsWith("PATIENT_RECORD_VIEWED "));
        assertThat(send("POST", "/visit-lookup", PHARMACIST, Map.of("pid", pid.substring(0, 6))).statusCode())
            .isEqualTo(404);
        assertThat(send("POST", "/visit-lookup", PHARMACIST, Map.of("pid", " ")).statusCode()).isEqualTo(400);
    }

    /** Unicode spaces that {@code strip()} removes would otherwise reach the database as empty text. */
    @Test
    void aDoseOrReasonOfOnlyUnicodeSpacesIsAFieldError() throws Exception {
        long id = saved(prescription(null)).get("id").asLong();
        for (String blank : new String[] {"\u2003", "\u001f\u2003", "\u00a0"}) {
            Map<String, Object> line = line(item);
            line.put("dose", blank);
            Map<String, Object> body = prescription(null);
            body.put("lines", List.of(line));
            assertThat(issues(body)).extracting(i -> i.split(" ")[0]).containsOnly("lines[0].dose");

            HttpResponse<String> response =
                send("POST", "/" + id + "/entered-in-error", PHARMACIST, Map.of("reason", blank));
            assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
        }
        assertThat(prescriptions()).isEqualTo(1);
    }
}
