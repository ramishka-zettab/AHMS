package com.zettab.ahms.numbering;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zettab.ahms.support.PostgresIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** AHMS-149: seed, reset rules, concurrency, rollback, database guards and the admin API. */
class NumberSequenceIT extends PostgresIntegrationTest {

    private static final String ADMIN = "settings.edit:F";

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    NumberSequenceService service;

    @Autowired
    PlatformTransactionManager transactions;

    /** A document type of its own, so tests never share a counter with each other or with the seed. */
    private String newType(String format, String reset) {
        String type = "T" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
        jdbc.update("INSERT INTO core.number_sequence (doc_type, name, format, reset) VALUES (?, 'Test', ?, ?)",
            type, format, reset);
        return type;
    }

    private HttpResponse<String> send(String method, String path, String grants, String body) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body))
            .header("X-Test-User", "admin-1").header("X-Test-Grants", grants)
            .header("Content-Type", "application/json");
        return HttpClient.newHttpClient().send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void theSeedHoldsTheDefaultFormatsFromQ8Q11AndQ14() {
        assertThat(jdbc.queryForObject("SELECT format || ' ' || reset FROM core.number_sequence WHERE doc_type = ?",
            String.class, "PATIENT")).isEqualTo("PID{NNNNNN} NEVER");
        assertThat(jdbc.queryForObject("SELECT format || ' ' || reset FROM core.number_sequence WHERE doc_type = ?",
            String.class, "INVOICE")).isEqualTo("INV-{YYYY}-{NNNNNN} YEARLY");
        assertThat(jdbc.queryForObject("SELECT format || ' ' || reset FROM core.number_sequence WHERE doc_type = ?",
            String.class, "RECEIPT")).isEqualTo("RCP-{YYYY}-{NNNNNN} YEARLY");
        assertThat(jdbc.queryForObject("SELECT format || ' ' || reset FROM core.number_sequence WHERE doc_type = ?",
            String.class, "APPOINTMENT_TOKEN")).isEqualTo("A-{NNN} DAILY");
        assertThat(jdbc.queryForObject("SELECT format || ' ' || reset FROM core.number_sequence WHERE doc_type = ?",
            String.class, "WALKIN_TOKEN")).isEqualTo("W-{NNN} DAILY");
        assertThat(jdbc.queryForObject("SELECT format || ' ' || reset FROM core.number_sequence WHERE doc_type = ?",
            String.class, "PRESCRIPTION")).isEqualTo("P-{NNNNNN} NEVER");
        assertThat(jdbc.queryForObject("SELECT format || ' ' || reset FROM core.number_sequence WHERE doc_type = ?",
            String.class, "VISIT")).isEqualTo("V-{YYYY}-{NNNNNN} YEARLY");
        // Every seeded format must parse under its own reset rule.
        jdbc.query("SELECT format, reset FROM core.number_sequence", rs -> {
            NumberFormat.parse(rs.getString("format"), ResetRule.valueOf(rs.getString("reset")));
        });
    }

    @Test
    void neverResetKeepsCountingAndStartsAtOne() {
        String type = newType("PID{NNNNNN}", "NEVER");
        assertThat(service.next(type, null, LocalDate.of(2027, 1, 1))).isEqualTo("PID000001");
        assertThat(service.next(type, null, LocalDate.of(2028, 6, 1))).isEqualTo("PID000002");
        assertThat(service.next(type, null, LocalDate.of(2030, 12, 31))).isEqualTo("PID000003");
    }

    @Test
    void yearlyResetStartsAgainOnTheFirstDayOfANewYear() {
        String type = newType("INV-{YYYY}-{NNNNNN}", "YEARLY");
        assertThat(service.next(type, null, LocalDate.of(2027, 12, 30))).isEqualTo("INV-2027-000001");
        assertThat(service.next(type, null, LocalDate.of(2027, 12, 31))).isEqualTo("INV-2027-000002");
        assertThat(service.next(type, null, LocalDate.of(2028, 1, 1))).isEqualTo("INV-2028-000001");
        assertThat(service.next(type, null, LocalDate.of(2028, 7, 4))).isEqualTo("INV-2028-000002");
    }

    @Test
    void dailyResetStartsAgainEachDay() {
        String type = newType("A-{NNN}", "DAILY");
        assertThat(service.next(type, null, LocalDate.of(2027, 3, 1))).isEqualTo("A-001");
        assertThat(service.next(type, null, LocalDate.of(2027, 3, 1))).isEqualTo("A-002");
        assertThat(service.next(type, null, LocalDate.of(2027, 3, 2))).isEqualTo("A-001");
    }

    @Test
    void aClockThatMovesBackNeverRestartsAPeriodSoNothingIsIssuedTwice() {
        String type = newType("A-{NNN}", "DAILY");
        assertThat(service.next(type, null, LocalDate.of(2027, 3, 2))).isEqualTo("A-001");
        assertThat(service.next(type, null, LocalDate.of(2027, 3, 1))).isEqualTo("A-002");
        assertThat(service.next(type, null, LocalDate.of(2027, 3, 2))).isEqualTo("A-003");
    }

    @Test
    void theDeviceShortNameGoesIntoTheNumber() {
        String type = newType("TMP-{DEVICE}-{NNNN}", "NEVER");
        assertThat(service.next(type, "REC1")).isEqualTo("TMP-REC1-0001");
        assertThatThrownBy(() -> service.next(type, null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void anUnknownDocumentTypeIsAProgrammingError() {
        assertThatThrownBy(() -> service.next("NO_SUCH_TYPE")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void fiftyParallelRequestsGetFiftyDifferentNumbers() throws Exception {
        String type = newType("X{NNNNNN}", "NEVER");
        int requests = 50;
        ExecutorService pool = Executors.newFixedThreadPool(requests);
        try {
            List<Callable<String>> calls = new ArrayList<>();
            for (int i = 0; i < requests; i++) {
                calls.add(() -> service.next(type));
            }
            Set<String> numbers = new java.util.HashSet<>();
            for (Future<String> f : pool.invokeAll(calls)) {
                numbers.add(f.get());
            }
            assertThat(numbers).hasSize(requests);
            assertThat(jdbc.queryForObject("SELECT last_value FROM core.number_sequence WHERE doc_type = ?",
                Long.class, type)).isEqualTo(requests);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void aNumberStaysUsedWhenTheCallersTransactionRollsBack() {
        String type = newType("R{NNNNNN}", "NEVER");
        TransactionTemplate outer = new TransactionTemplate(transactions);
        String[] first = new String[1];
        assertThatThrownBy(() -> outer.executeWithoutResult(status -> {
            first[0] = service.next(type);
            throw new IllegalStateException("the caller fails after taking a number");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(first[0]).isEqualTo("R000001");
        assertThat(service.next(type)).isEqualTo("R000002");
    }

    @Test
    void theDatabaseRefusesToMoveACounterBackToDeleteARowOrToChangeTheResetRule() {
        String type = newType("G{NNN}", "NEVER");
        service.next(type);
        service.next(type);
        assertThatThrownBy(() -> jdbc.update("UPDATE core.number_sequence SET last_value = 1 WHERE doc_type = ?", type))
            .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("DELETE FROM core.number_sequence WHERE doc_type = ?", type))
            .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE core.number_sequence SET reset = 'DAILY' WHERE doc_type = ?", type))
            .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE core.number_sequence SET doc_type = 'OTHER' WHERE doc_type = ?", type))
            .isInstanceOf(DataAccessException.class);
    }

    @Test
    void theDatabaseRefusesToMoveAnUnresetCounterBackByAddingAPeriodDate() {
        String type = newType("B{NNN}", "NEVER");
        service.next(type);
        service.next(type);
        assertThatThrownBy(() -> jdbc.update(
            "UPDATE core.number_sequence SET last_value = 1, last_reset = DATE '2030-01-01' WHERE doc_type = ?", type))
            .isInstanceOf(DataAccessException.class);
    }

    @Test
    void manyCallersInsideTheirOwnTransactionsDoNotRunTheConnectionPoolDry() throws Exception {
        String type = newType("P{NNNNNN}", "NEVER");
        int callers = 40; // more than the pool of the main database connection
        ExecutorService pool = Executors.newFixedThreadPool(callers);
        TransactionTemplate outer = new TransactionTemplate(transactions);
        try {
            List<Callable<String>> calls = new ArrayList<>();
            for (int i = 0; i < callers; i++) {
                calls.add(() -> outer.execute(status -> {
                    jdbc.queryForObject("SELECT 1", Integer.class); // the caller now holds its connection
                    return service.next(type);
                }));
            }
            Set<String> numbers = new java.util.HashSet<>();
            for (Future<String> f : pool.invokeAll(calls, 25, java.util.concurrent.TimeUnit.SECONDS)) {
                numbers.add(f.get());
            }
            assertThat(numbers).hasSize(callers);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void theDatabaseRefusesAFormatWithoutACounter() {
        assertThatThrownBy(() -> newType("NOCOUNTER", "NEVER")).isInstanceOf(DataAccessException.class);
    }

    @Test
    void changingTheFormatChangesOnlyTheNextNumbers() throws Exception {
        String type = newType("OLD-{NNNNNN}", "NEVER");
        String issued = service.next(type);
        HttpResponse<String> changed = send("PUT", "/api/v1/admin/number-sequences/" + type, ADMIN,
            "{\"format\":\"NEW-{NNNNNNNN}\"}");
        assertThat(changed.statusCode()).isEqualTo(200);
        assertThat(issued).isEqualTo("OLD-000001");
        assertThat(service.next(type)).isEqualTo("NEW-00000002");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit.audit_event WHERE action = 'NUMBER_FORMAT_CHANGED' "
            + "AND entity_id = ?", Integer.class, type)).isEqualTo(1);
    }

    @Test
    void anInvalidFormatIsRefusedWithTheFieldAndNothingChanges() throws Exception {
        String type = newType("OK-{NNNNNN}", "NEVER");
        HttpResponse<String> noCounter = send("PUT", "/api/v1/admin/number-sequences/" + type, ADMIN,
            "{\"format\":\"NO-COUNTER\"}");
        assertThat(noCounter.statusCode()).isEqualTo(400);
        assertThat(noCounter.body()).contains("\"field\":\"format\"").contains("validation.NumberFormatCounter");
        String yearly = newType("INV-{YYYY}-{NNNNNN}", "YEARLY");
        HttpResponse<String> noYear = send("PUT", "/api/v1/admin/number-sequences/" + yearly, ADMIN,
            "{\"format\":\"INV-{NNNNNN}\"}");
        assertThat(noYear.statusCode()).isEqualTo(400);
        assertThat(noYear.body()).contains("validation.NumberFormatYearRequired");
        assertThat(send("PUT", "/api/v1/admin/number-sequences/" + type, ADMIN, "{\"format\":\"\"}").statusCode())
            .isEqualTo(400);
        assertThat(jdbc.queryForObject("SELECT format FROM core.number_sequence WHERE doc_type = ?", String.class,
            type)).isEqualTo("OK-{NNNNNN}");
    }

    @Test
    void previewShowsTheNextNumberWithoutUsingItUp() throws Exception {
        String type = newType("PV{NNNN}", "NEVER");
        service.next(type);
        HttpResponse<String> preview = send("POST", "/api/v1/admin/number-sequences/" + type + "/preview", ADMIN,
            "{\"format\":\"Q-{NNNNN}\"}");
        assertThat(preview.statusCode()).isEqualTo(200);
        assertThat(preview.body()).contains("\"next\":\"Q-00002\"");
        assertThat(service.next(type)).isEqualTo("PV0002");
        assertThat(send("POST", "/api/v1/admin/number-sequences/NO_SUCH/preview", ADMIN, "{\"format\":\"Q-{NNN}\"}")
            .statusCode()).isEqualTo(404);
    }

    @Test
    void theListShowsEachTypeWithItsNextNumber() throws Exception {
        String type = newType("LS{NNNN}", "NEVER");
        service.next(type);
        HttpResponse<String> list = send("GET", "/api/v1/admin/number-sequences", ADMIN, null);
        assertThat(list.statusCode()).isEqualTo(200);
        assertThat(list.body()).contains("\"docType\":\"" + type + "\"").contains("\"next\":\"LS0002\"")
            .contains("\"docType\":\"PATIENT\"");
        assertThat(list.body().chars().filter(c -> c == '{').count()).isGreaterThan(5);
    }

    @Test
    void onlySettingsEditCanUseTheAdminApi() throws Exception {
        assertThat(send("GET", "/api/v1/admin/number-sequences", "patient.view:F", null).statusCode()).isEqualTo(403);
        assertThat(send("PUT", "/api/v1/admin/number-sequences/PATIENT", "patient.view:F",
            "{\"format\":\"PID{NNNNNN}\"}").statusCode()).isEqualTo(403);
        HttpResponse<String> anonymous = HttpClient.newHttpClient().send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/admin/number-sequences")).build(),
            HttpResponse.BodyHandlers.ofString());
        assertThat(anonymous.statusCode()).isEqualTo(401);
    }

    @Test
    void previewAgreesWithWhatIsIssuedNext() {
        String type = newType("INV-{YYYY}-{NNNNNN}", "YEARLY");
        service.next(type);
        String predicted = service.preview(type, "INV-{YYYY}-{NNNNNN}");
        assertThat(service.next(type)).isEqualTo(predicted);
        Set<String> distinct = List.of(predicted, service.next(type)).stream().collect(Collectors.toSet());
        assertThat(distinct).hasSize(2);
    }
}
