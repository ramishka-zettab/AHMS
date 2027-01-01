package com.zettab.ahms.prescription;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.numbering.NumberSequenceService;
import com.zettab.ahms.pharmacy.LotState;
import com.zettab.ahms.pharmacy.MovementType;
import com.zettab.ahms.pharmacy.NewLot;
import com.zettab.ahms.pharmacy.StockLine;
import com.zettab.ahms.pharmacy.StockPosting;
import com.zettab.ahms.pharmacy.StockService;
import com.zettab.ahms.support.PostgresIntegrationTest;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** AHMS-121: the dispense and send-back endpoints, with synthetic data only. */
class DispensingIT extends PostgresIntegrationTest {

    private static final String GRANT = "pharmacy.dispense:F";
    private static final String COUNTER = "PH:FULL";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    StockService stock;

    private final HttpClient http = HttpClient.newHttpClient();
    private String user;
    private long patient;
    private long doctor;
    private long item;

    @BeforeEach
    void setUp() {
        user = String.valueOf(PrescriptionFixtures.user(jdbc));
        patient = PrescriptionFixtures.patient(jdbc);
        doctor = PrescriptionFixtures.doctor(jdbc, true);
        item = PrescriptionFixtures.medicine(jdbc, false);
    }

    private static LocalDate today() {
        return LocalDate.now(NumberSequenceService.HOSPITAL_ZONE);
    }

    /** A checked prescription of a visit, with one line per quantity (medicine, quantity pairs). */
    private long prescription(String visitType, long[][] lines) {
        long visit = jdbc.queryForObject("INSERT INTO opd.visit (visit_no, patient_id, doctor_id, visit_date, "
            + "visit_type, status, source, created_by, completed_at, consultation_amount) VALUES (?, ?, ?, ?, ?, "
            + "'COMPLETED', 'WALK_IN', 'it', now(), 0) RETURNING id", Long.class,
            "IT" + PrescriptionFixtures.unique(), patient, doctor, today(), visitType);
        var transaction = new org.springframework.transaction.support.TransactionTemplate(
            new org.springframework.jdbc.support.JdbcTransactionManager(jdbc.getDataSource()));
        return transaction.execute(status -> {
            long id = jdbc.queryForObject("INSERT INTO clinical.prescription (entry_key, rx_no, patient_id, "
                + "visit_id, doctor_id, event_at, entered_at, entered_by, checked_at, checked_by) VALUES (?, ?, ?, "
                + "?, ?, now(), now(), '1', now(), '1') RETURNING id", Long.class, UUID.randomUUID(),
                "IT-" + PrescriptionFixtures.unique(), patient, visit, doctor);
            for (int i = 0; i < lines.length; i++) {
                jdbc.update("INSERT INTO clinical.prescription_line (prescription_id, line_no, item_id, dose, route, "
                    + "days, qty, unit_code) VALUES (?, ?, ?, '1 g', 'ORAL', 5, ?, 'G')", id, i + 1, lines[i][0],
                    lines[i][1]);
            }
            return id;
        });
    }

    private long prescription(String visitType, long qty) {
        return prescription(visitType, new long[][] {{item, qty}});
    }

    /** A counter lot. An expired one is received as if on a day when it was still good. */
    private long lot(long medicine, LocalDate expiry, int grams) {
        String lotNo = PrescriptionFixtures.unique();
        Instant received = expiry.isBefore(today()) ? Instant.now().minus(400, ChronoUnit.DAYS) : null;
        stock.post(new StockPosting(lotNo, "TEST", "1", "tester", received, List.of(StockLine.intoLot(
            MovementType.RECEIPT, new NewLot(medicine, "PH", lotNo, expiry, LotState.AVAILABLE),
            BigDecimal.valueOf(grams), "G", null))));
        return jdbc.queryForObject("SELECT id FROM pharmacy.lot WHERE lot_no = ?", Long.class, lotNo);
    }

    private BigDecimal onHand(long lot) {
        return jdbc.queryForObject("SELECT on_hand FROM pharmacy.stock_balance WHERE lot_id = ?", BigDecimal.class,
            lot);
    }

    private String status(long rx) {
        return jdbc.queryForObject("SELECT status FROM clinical.prescription WHERE id = ?", String.class, rx);
    }

    private long charges(long rx) {
        return jdbc.queryForObject("SELECT count(*) FROM billing.charge c JOIN pharmacy.dispensing d "
            + "ON c.source_id = d.id::text AND c.source_module = 'pharmacy' WHERE d.prescription_id = ?", Long.class,
            rx);
    }

    private HttpResponse<String> post(String path, String grants, String stores, Object body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(
                URI.create("http://localhost:" + port + "/api/v1/prescriptions/" + path))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        if (grants != null) {
            request.header("X-Test-User", user).header("X-Test-Grants", grants).header("X-Test-Stores", stores);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static Map<String, Object> request(UUID key, boolean checkedWithPrescriber) {
        return Map.of("entryKey", key.toString(), "checkedWithPrescriber", checkedWithPrescriber);
    }

    private JsonNode dispensed(long rx, UUID key) throws Exception {
        HttpResponse<String> response = post(rx + "/dispensings", GRANT, COUNTER, request(key, false));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return JSON.readTree(response.body());
    }

    private int refused(long rx) throws Exception {
        return post(rx + "/dispensings", GRANT, COUNTER, request(UUID.randomUUID(), false)).statusCode();
    }

    @Test
    void theEarliestBatchIsUsedAndAnExpiredOneNever() throws Exception {
        long expired = lot(item, today().minusDays(1), 100);
        long later = lot(item, today().plusDays(300), 100);
        long sooner = lot(item, today().plusDays(30), 4);
        long rx = prescription("NON_PAYING", 10);

        JsonNode saved = dispensed(rx, UUID.randomUUID());

        assertThat(onHand(expired)).isEqualByComparingTo("100");
        assertThat(onHand(sooner)).isEqualByComparingTo("0");
        assertThat(onHand(later)).isEqualByComparingTo("94");
        assertThat(saved.get("status").asString()).isEqualTo("DISPENSED");
        assertThat(status(rx)).isEqualTo("DISPENSED");
        assertThat(saved.get("lines").get(0).get("lots").get(0).get("lotId").asLong()).isEqualTo(sooner);
        assertThat(charges(rx)).as("a non-paying visit is not charged").isZero();
    }

    @Test
    void aPayingVisitIsChargedTheCatalogueSellingPrice() throws Exception {
        lot(item, today().plusDays(30), 100);
        long rx = prescription("PAYING", 10);

        dispensed(rx, UUID.randomUUID());

        assertThat(jdbc.queryForObject("SELECT kind || ' ' || qty::float || ' ' || unit_price || ' ' || amount || ' ' "
            + "|| price_item_id FROM billing.charge c JOIN pharmacy.dispensing d ON c.source_id = d.id::text "
            + "AND c.source_module = 'pharmacy' WHERE d.prescription_id = ?", String.class, rx))
            .isEqualTo("PHARMACY 10 22.22 222.20 " + item);
    }

    @Test
    void aChargeThatFailsLeavesTheStockAndThePrescriptionAsTheyWere() throws Exception {
        long lot = lot(item, today().plusDays(30), 100);
        jdbc.update("UPDATE pharmacy.item SET sale_price = NULL WHERE id = ?", item);
        long rx = prescription("PAYING", 10);

        assertThat(refused(rx)).isEqualTo(400);

        assertThat(onHand(lot)).isEqualByComparingTo("100");
        assertThat(status(rx)).isEqualTo("CHECKED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pharmacy.dispensing WHERE prescription_id = ?",
            Long.class, rx)).isZero();
    }

    @Test
    void aRetryMovesAndChargesOnce() throws Exception {
        long lot = lot(item, today().plusDays(30), 100);
        long rx = prescription("PAYING", 10);
        UUID key = UUID.randomUUID();

        JsonNode first = dispensed(rx, key);
        JsonNode second = dispensed(rx, key);

        assertThat(second).isEqualTo(first);
        assertThat(onHand(lot)).isEqualByComparingTo("90");
        assertThat(charges(rx)).isEqualTo(1);
        long other = prescription("PAYING", 1);
        assertThat(post(other + "/dispensings", GRANT, COUNTER, request(key, false)).statusCode()).isEqualTo(409);
    }

    @Test
    void aShortLineWaitsAndIsDispensedLater() throws Exception {
        long scarce = PrescriptionFixtures.medicine(jdbc, false);
        lot(item, today().plusDays(30), 100);
        long rx = prescription("NON_PAYING", new long[][] {{item, 10}, {scarce, 5}});

        JsonNode first = dispensed(rx, UUID.randomUUID());
        assertThat(first.get("status").asString()).isEqualTo("PART_DISPENSED");
        assertThat(first.get("waitingLines").get(0).asInt()).isEqualTo(2);
        assertThat(refused(rx)).as("nothing can be given").isEqualTo(409);

        long lot = lot(scarce, today().plusDays(30), 5);
        assertThat(dispensed(rx, UUID.randomUUID()).get("status").asString()).isEqualTo("DISPENSED");
        assertThat(onHand(lot)).isEqualByComparingTo("0");
    }

    @Test
    void twoLinesOfOneMedicineDoNotCountTheSameStockTwice() throws Exception {
        long lot = lot(item, today().plusDays(30), 15);
        long rx = prescription("NON_PAYING", new long[][] {{item, 10}, {item, 10}});

        JsonNode saved = dispensed(rx, UUID.randomUUID());

        assertThat(saved.get("status").asString()).isEqualTo("PART_DISPENSED");
        assertThat(onHand(lot)).isEqualByComparingTo("5");
    }

    @Test
    void anAllergyMatchNeedsTheCheckWithThePrescriber() throws Exception {
        long lot = lot(item, today().plusDays(30), 100);
        String name = jdbc.queryForObject("SELECT name_en FROM pharmacy.item WHERE id = ?", String.class, item);
        jdbc.update("INSERT INTO patient.allergy (patient_id, substance, recorded_by) VALUES (?, ?, ?)", patient,
            name, Long.parseLong(user));
        long rx = prescription("NON_PAYING", 10);

        assertThat(refused(rx)).isEqualTo(400);
        assertThat(onHand(lot)).isEqualByComparingTo("100");

        HttpResponse<String> confirmed = post(rx + "/dispensings", GRANT, COUNTER, request(UUID.randomUUID(), true));
        assertThat(confirmed.statusCode()).as(confirmed.body()).isEqualTo(201);
        assertThat(jdbc.queryForObject("SELECT allergy_confirmed_by FROM pharmacy.dispensing WHERE "
            + "prescription_id = ?", String.class, rx)).isEqualTo(user);
    }

    @Test
    void bothActionsNeedSignInTheFullGrantAndTheCounter() throws Exception {
        lot(item, today().plusDays(30), 100);
        long rx = prescription("NON_PAYING", 10);
        Map<String, Map<String, Object>> calls = Map.of(rx + "/dispensings", request(UUID.randomUUID(), false),
            rx + "/send-back", Map.of("reasonCode", "UNCLEAR"));
        for (var call : calls.entrySet()) {
            assertThat(post(call.getKey(), null, null, call.getValue()).statusCode()).isEqualTo(401);
            assertThat(post(call.getKey(), "patient.view:F", COUNTER, call.getValue()).statusCode()).isEqualTo(403);
            assertThat(post(call.getKey(), "pharmacy.dispense:L", COUNTER, call.getValue()).statusCode())
                .isEqualTo(403);
        }
        assertThat(post(rx + "/dispensings", GRANT, "PH:VIEW", request(UUID.randomUUID(), false)).statusCode())
            .isEqualTo(403);
        assertThat(status(rx)).isEqualTo("CHECKED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit.audit_event WHERE action = 'ACCESS_REFUSED' "
            + "AND user_id = ?", Long.class, user)).isPositive();
    }

    @Autowired
    PrescriptionHistorySource history;

    /** From now the catalogue dispenses the medicine in a unit of {@code grams}, sold at 20.00 each. */
    private void dispenseIn(int grams) {
        String unit = "IT_" + PrescriptionFixtures.unique();
        jdbc.update("INSERT INTO pharmacy.unit (code) VALUES (?)", unit);
        jdbc.update("INSERT INTO pharmacy.item_unit_conversion (item_id, unit_code, factor_to_base) VALUES (?, ?, ?)",
            item, unit, grams);
        jdbc.update("UPDATE pharmacy.item SET dispensed_unit_code = ?, sale_price = 20.00 WHERE id = ?", unit, item);
    }

    @Test
    void theChargeIsForTheQuantityInTheUnitTheMedicineIsSoldIn() throws Exception {
        long lot = lot(item, today().plusDays(30), 1000);
        long rx = prescription("PAYING", 250);
        dispenseIn(100);

        dispensed(rx, UUID.randomUUID());

        assertThat(onHand(lot)).isEqualByComparingTo("750");
        assertThat(jdbc.queryForObject("SELECT qty::float || ' ' || amount FROM billing.charge c JOIN "
            + "pharmacy.dispensing d ON c.source_id = d.id::text AND c.source_module = 'pharmacy' "
            + "WHERE d.prescription_id = ?", String.class, rx)).isEqualTo("2.5 50.00");
    }

    @Test
    void aQuantityThatCannotBeChargedDoesNotStopANonPayingVisit() throws Exception {
        lot(item, today().plusDays(30), 100);
        long paying = prescription("PAYING", 10);
        long free = prescription("NON_PAYING", 10);
        dispenseIn(3);

        assertThat(refused(paying)).isEqualTo(400);
        assertThat(status(paying)).isEqualTo("CHECKED");
        dispensed(free, UUID.randomUUID());
    }

    /** Rounding is a finance decision (M12, open), so a part of a cent is refused and nothing moves. */
    @Test
    void anAmountThatIsNotWholeCentsIsRefused() throws Exception {
        long lot = lot(item, today().plusDays(30), 100);
        jdbc.update("UPDATE pharmacy.item SET sale_price = 22.25 WHERE id = ?", item);
        long visitRx = prescription("PAYING", 10);
        dispenseIn(4);
        jdbc.update("UPDATE pharmacy.item SET sale_price = 22.25 WHERE id = ?", item);
        long rx = prescription("PAYING", 6);

        assertThat(refused(rx)).isEqualTo(400);
        assertThat(onHand(lot)).isEqualByComparingTo("100");
        assertThat(status(visitRx)).isEqualTo("CHECKED");
    }

    @Test
    void theHistorySaysThatAPrescriptionWasSentBack() throws Exception {
        long sent = prescription("NON_PAYING", 10);
        post(sent + "/send-back", GRANT, COUNTER, Map.of("reasonCode", "UNCLEAR"));
        assertThat(history.events(patient)).singleElement()
            .satisfies(e -> assertThat(e.details()).containsEntry("prescriptionState", "SENT_BACK"));
    }

    @Test
    void sendingBackAndDispensingAreAudited() throws Exception {
        lot(item, today().plusDays(30), 100);
        long sent = prescription("NON_PAYING", 10);
        assertThat(post(sent + "/send-back", GRANT, COUNTER, Map.of("reasonCode", "UNCLEAR")).statusCode())
            .isEqualTo(204);
        assertThat(status(sent)).isEqualTo("SENT_BACK");
        assertThat(post(sent + "/send-back", GRANT, COUNTER, Map.of("reasonCode", "UNCLEAR")).statusCode())
            .isEqualTo(409);
        long fresh = prescription("NON_PAYING", 10);
        assertThat(post(fresh + "/send-back", GRANT, COUNTER, Map.of("reasonCode", "NOPE")).statusCode())
            .isEqualTo(400);

        assertThat(jdbc.queryForList("SELECT action FROM audit.audit_event WHERE entity = 'prescription' "
            + "AND entity_id = ?", String.class, String.valueOf(sent))).contains("PRESCRIPTION_SENT_BACK");

        long given = prescription("NON_PAYING", 10);
        dispensed(given, UUID.randomUUID());
        assertThat(jdbc.queryForList("SELECT action FROM audit.audit_event WHERE entity = 'prescription' "
            + "AND entity_id = ?", String.class, String.valueOf(given))).contains("PRESCRIPTION_DISPENSED");
    }
}
