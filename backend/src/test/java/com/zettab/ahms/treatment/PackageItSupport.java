package com.zettab.ahms.treatment;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.numbering.NumberSequenceService;
import com.zettab.ahms.support.PostgresIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Synthetic packages and calls shared by the package tests (AHMS-53). */
abstract class PackageItSupport extends PostgresIntegrationTest {

    static final String ADMIN = "settings.edit:F";
    static final String PACKAGES = "/api/v1/treatment/packages";
    static final JsonMapper JSON = JsonMapper.builder().build();
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    Clock clock;

    private String user;

    String user() {
        if (user == null) {
            user = String.valueOf(jdbc.queryForObject("INSERT INTO core.app_user (username, display_name, status) "
                + "VALUES (?, 'Package Tester', 'ACTIVE') RETURNING id", Long.class, "p-" + UUID.randomUUID()));
        }
        return user;
    }

    HttpResponse<String> send(String method, String path, String grants, String body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .method(method,
                body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body))
            .header("Content-Type", "application/json");
        if (grants != null) {
            request.header("X-Test-User", user()).header("X-Test-Grants", grants);
        }
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    static String unique() {
        return "T" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
    }

    LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), NumberSequenceService.HOSPITAL_ZONE);
    }

    long priceItem(String category, String amount) throws Exception {
        HttpResponse<String> created = send("POST", "/api/v1/billing/price-items", ADMIN, "{\"category\":\"" + category
            + "\",\"nameEn\":\"" + unique() + "\",\"price\":{\"amount\":" + amount + ",\"effectiveFrom\":\""
            + today() + "\",\"reason\":\"Test\"}}");
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        return JSON.readTree(created.body()).get("id").asLong();
    }

    ObjectNode packageBody(long priceItem) {
        return JSON.createObjectNode().put("nameEn", unique()).put("nameSi", "පරීක්ෂණ").put("days", 7)
            .put("sessions", 3).put("priceItemId", priceItem);
    }

    JsonNode createPackage(ObjectNode body) throws Exception {
        HttpResponse<String> created = send("POST", PACKAGES, ADMIN, body.toString());
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        return JSON.readTree(created.body());
    }

    long id(String sql, Object... args) {
        return jdbc.queryForObject(sql + " RETURNING id", Long.class, args);
    }

    long patient(String number) {
        return id("INSERT INTO patient.patient (pid, first_name, sex_code, date_of_birth, preferred_language, "
            + "patient_type_default) VALUES (?, 'Test', 'M', DATE '1980-01-01', 'EN', 'PAYING')", number);
    }

    long room() {
        return id("INSERT INTO treatment.therapy_room (name, room_type_code) VALUES (?, 'TEST')", unique());
    }

    long doctor() {
        return id("INSERT INTO opd.doctor_profile (user_id, registration_number) VALUES (?, ?)",
            id("INSERT INTO core.app_user (username, display_name) VALUES (?, 'Test doctor')",
                unique().toLowerCase()), unique());
    }

    long visit(long ofPatient, String type, int daysAgo) {
        return id("INSERT INTO opd.visit (visit_no, patient_id, doctor_id, visit_date, visit_type, source, created_by) "
            + "VALUES (?, ?, ?, ?, ?, 'WALK_IN', 'test')", unique(), ofPatient, doctor(), today().minusDays(daysAgo),
            type);
    }

    long packageOf(int sessions) throws Exception {
        return createPackage(packageBody(priceItem("PACKAGE", "42000.00")).put("sessions", sessions)).get("id")
            .asLong();
    }

    static void refused(HttpResponse<String> response, String field, String code) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
        JsonNode issue = JSON.readTree(response.body()).get("fieldErrors").get(0);
        assertThat(issue.get("field").asString()).isEqualTo(field);
        assertThat(issue.get("messageKey").asString()).isEqualTo("validation." + code);
    }

    int audited(String action, long id) {
        return jdbc.queryForObject("SELECT count(*) FROM audit.audit_event WHERE action = ? AND entity_id = ?",
            Integer.class, action, String.valueOf(id));
    }

    static <T> List<Future<T>> together(Callable<T> first, Callable<T> second) throws Exception {
        CyclicBarrier start = new CyclicBarrier(2);
        try (ExecutorService threads = Executors.newFixedThreadPool(2)) {
            return threads.invokeAll(List.of(first, second).stream().<Callable<T>>map(work -> () -> {
                start.await();
                return work.call();
            }).toList());
        }
    }
}
