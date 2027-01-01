package com.zettab.ahms.treatment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zettab.ahms.billing.PayerType;
import com.zettab.ahms.settings.SettingKeys;
import com.zettab.ahms.settings.SettingOverrides;
import com.zettab.ahms.settings.SettingsService;
import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** AHMS-53: a package is sold and charged once, its sessions are used once, and an unused one can be cancelled. */
class EntitlementIT extends PackageItSupport {

    private static final String PATH = "/api/v1/treatment/entitlements";
    private static final String SELL = "package.sell:F";
    private static final String CANCEL = "package.cancel:F";

    @Autowired
    SettingsService settings;

    @Autowired
    EntitlementService entitlements;

    private SettingOverrides overrides;
    private String pid;
    private long patient;
    private long visit;
    private long packageId;

    @BeforeEach
    void setUp() throws Exception {
        overrides = new SettingOverrides(jdbc, settings);
        overrides.set(SettingKeys.LIMITS_PACKAGE_VALIDITY, "30");
        overrides.set(SettingKeys.LIMITS_PACKAGE_CANCEL_WINDOW, "7");
        overrides.set(SettingKeys.LIMITS_PACKAGE_NEARLY_USED, "2");
        pid = unique();
        patient = patient(pid);
        visit = visit(patient, "PAYING", 0);
        packageId = packageOf(5);
    }

    @AfterEach
    void tearDown() {
        overrides.close();
    }

    private String sale(long atVisit, long ofPackage, String key) {
        return JSON.createObjectNode().put("visitId", atVisit).put("packageId", ofPackage).put("requestKey", key)
            .toString();
    }

    private JsonNode sell() throws Exception {
        HttpResponse<String> sold = send("POST", PATH, SELL, sale(visit, packageId, unique()));
        assertThat(sold.statusCode()).as(sold.body()).isEqualTo(201);
        return JSON.readTree(sold.body());
    }

    private int sessions;

    private long session(long ofPatient, String status, int daysAgo) {
        long therapy = id("INSERT INTO treatment.therapy (name_en, duration_minutes, room_type_code, staff_count, "
            + "price_item_id) SELECT ?, 60, 'TEST', 1, price_item_id FROM treatment.package_def WHERE id = ?",
            unique(), packageId);
        boolean reason = !status.equals("DONE") && !status.equals("SCHEDULED");
        // One hour each, two hours apart, so that the sessions of a test never clash.
        return id("INSERT INTO treatment.therapy_session (patient_id, therapy_id, room_id, starts_at, "
            + "duration_minutes, buffer_minutes, status, reason_code, created_by) "
            + "VALUES (?, ?, ?, (?::date + make_interval(hours => ?)) AT TIME ZONE 'Asia/Colombo', 60, 0, ?, ?, "
            + "'test')", ofPatient, therapy, room(), today().minusDays(daysAgo).toString(), 2 * sessions++, status,
            reason ? "TEST" : null);
    }

    private int uses(long entitlement) {
        return jdbc.queryForObject("SELECT count(*) FROM treatment.entitlement_usage WHERE entitlement_id = ?",
            Integer.class, entitlement);
    }

    private List<BigDecimal> charges() {
        return jdbc.queryForList("SELECT amount FROM billing.charge WHERE patient_id = ? ORDER BY id",
            BigDecimal.class, patient);
    }

    private JsonNode search(String ofPid, String state) throws Exception {
        HttpResponse<String> found = send("POST", PATH + "/search", "package.sell:L",
            JSON.createObjectNode().put("pid", ofPid).put("state", state).toString());
        assertThat(found.statusCode()).as(found.body()).isEqualTo(200);
        return JSON.readTree(found.body()).get("items");
    }

    private HttpResponse<String> cancel(long id) throws Exception {
        return send("POST", PATH + "/" + id + "/cancel", CANCEL, "{\"reason\":\"Test reason\"}");
    }

    /** Runs both at the same moment. */
    @Test
    void theLookupOffersTodaysVisitsAndThePackagesInUse() throws Exception {
        visit(patient, "PAYING", 1);
        JsonNode offer = JSON.readTree(send("POST", PATH + "/lookup", SELL, "{\"pid\":\" " + pid + " \"}").body());
        assertThat(offer.get("patientName").asString()).isEqualTo("Test");
        assertThat(offer.get("visits").size()).isEqualTo(1);
        assertThat(offer.get("visits").get(0).get("visitId").asLong()).isEqualTo(visit);
        assertThat(offer.get("validityDays").asInt()).isEqualTo(30);
        assertThat(offer.get("packages").findValuesAsString("id")).contains(String.valueOf(packageId));
        assertThat(audited("PATIENT_RECORD_VIEWED", patient)).isEqualTo(1);
        assertThat(send("POST", PATH + "/lookup", SELL, "{\"pid\":\"NOPE\"}").statusCode()).isEqualTo(404);
    }

    @Test
    void aSaleGivesANumberedPackageAndOneCharge() throws Exception {
        JsonNode sold = sell();
        assertThat(sold.get("entitlementNo").asString()).matches("PKS-\\d{6,}");
        assertThat(sold.get("pid").asString()).isEqualTo(pid);
        assertThat(sold.get("sessionsTotal").asInt()).isEqualTo(5);
        assertThat(sold.get("sessionsUsed").asInt()).isZero();
        assertThat(sold.get("validFrom").asString()).isEqualTo(today().toString());
        assertThat(sold.get("validTo").asString()).isEqualTo(today().plusDays(29).toString());
        assertThat(sold.get("state").asString()).isEqualTo("ACTIVE");
        assertThat(sold.get("charged").asBoolean()).isTrue();
        assertThat(charges()).containsExactly(new BigDecimal("42000.00"));
        assertThat(jdbc.queryForObject("SELECT kind || ' ' || visit_id FROM billing.charge WHERE patient_id = ?",
            String.class, patient)).isEqualTo("PACKAGE " + visit);
        assertThat(audited("PACKAGE_SOLD", sold.get("id").asLong())).isEqualTo(1);
    }

    @Test
    void theSameRequestSellsOnce() throws Exception {
        String body = sale(visit, packageId, unique());
        for (Future<HttpResponse<String>> sold : together(() -> send("POST", PATH, SELL, body),
                () -> send("POST", PATH, SELL, body))) {
            assertThat(sold.get().statusCode()).as(sold.get().body()).isEqualTo(201);
        }
        assertThat(send("POST", PATH, SELL, body).statusCode()).isEqualTo(201);
        assertThat(search(pid, null).size()).isEqualTo(1);
        assertThat(charges()).hasSize(1);

        String otherPackage = sale(visit, packageOf(1), JSON.readTree(body).get("requestKey").asString());
        assertThat(send("POST", PATH, SELL, otherPackage).statusCode()).isEqualTo(409);
    }

    @Test
    void aNonPayingPatientGetsThePackageWithoutACharge() throws Exception {
        jdbc.update("UPDATE opd.visit SET visit_type = 'NON_PAYING' WHERE id = ?", visit);
        assertThat(sell().get("charged").asBoolean()).isFalse();
        assertThat(charges()).isEmpty();
    }

    @Test
    void aPackageIsSoldWithAnAdmission() {
        long admission = id("INSERT INTO ipd.admission (admission_no, patient_id, doctor_id, ward_type, admitted_at, "
            + "created_by) VALUES (?, ?, ?, 'PAYING', now(), 'test')", unique(), patient, doctor());
        entitlements.sell(new PackageSale(patient, null, admission, PayerType.PAYING, packageId, unique(), user()));
        assertThat(jdbc.queryForObject("SELECT admission_id FROM billing.charge WHERE patient_id = ?", Long.class,
            patient)).isEqualTo(admission);
    }

    @Test
    void whatCannotBeSoldIsRefusedAndLeavesNothing() throws Exception {
        refused(send("POST", PATH, SELL, sale(visit(patient, "PAYING", 1), packageId, unique())), "visitId",
            "Unknown");
        refused(send("POST", PATH, SELL, sale(visit, 0, unique())), "packageId", "Unknown");
        jdbc.update("UPDATE treatment.package_def SET active = false WHERE id = ?", packageId);
        refused(send("POST", PATH, SELL, sale(visit, packageId, unique())), "packageId", "Unknown");
        jdbc.update("UPDATE treatment.package_def SET active = true WHERE id = ?", packageId);
        jdbc.update("UPDATE treatment.package_def SET price_item_id = ? WHERE id = ?", id("INSERT INTO "
            + "billing.price_item (category, name_en, created_by) VALUES ('PACKAGE', ?, 'test')", unique()), packageId);
        refused(send("POST", PATH, SELL, sale(visit, packageId, unique())), "priceItemId", "NoPrice");
        overrides.set(SettingKeys.LIMITS_PACKAGE_VALIDITY, null);
        refused(send("POST", PATH, SELL, sale(visit, packageId, unique())), "packageValidity", "NotSet");
        assertThat(search(pid, null).size()).isZero();
        assertThat(charges()).isEmpty();
    }

    /** SC12 and SC17: a used session lowers what is left and is no new revenue. */
    @Test
    void aCompletedOrPartialSessionUsesOneAndChargesNothing() throws Exception {
        long sold = sell().get("id").asLong();
        assertThat(entitlements.useSession(sold, session(patient, "DONE", 0), user())).isTrue();
        assertThat(entitlements.useSession(sold, session(patient, "PARTIAL", -1), user())).isTrue();
        assertThat(entitlements.useSession(sold, session(patient, "SKIPPED", -2), user())).isFalse();
        assertThat(search(pid, null).get(0).get("sessionsUsed").asInt()).isEqualTo(2);
        assertThat(charges()).hasSize(1);
        assertThat(audited("PACKAGE_SESSION_USED", sold)).isEqualTo(2);
    }

    /** "One package session = one therapy day" (AHMS-61). */
    @Test
    void theTherapiesOfOneDayUseOneSessionTogether() throws Exception {
        packageId = packageOf(1);
        long sold = sell().get("id").asLong();
        assertThat(entitlements.useSession(sold, session(patient, "DONE", 0), user())).isTrue();
        assertThat(entitlements.useSession(sold, session(patient, "DONE", 0), user())).isTrue();
        assertThat(search(pid, null).get(0).get("sessionsUsed").asInt()).isEqualTo(1);
        long nextDay = session(patient, "DONE", -1);
        assertThatThrownBy(() -> entitlements.useSession(sold, nextDay, user()))
            .isInstanceOf(PackageConflictException.class);
    }

    @Test
    void aDoubleClickUsesOneSession() throws Exception {
        long sold = sell().get("id").asLong();
        long session = session(patient, "DONE", 0);
        for (Future<Boolean> used : together(() -> entitlements.useSession(sold, session, user()),
                () -> entitlements.useSession(sold, session, user()))) {
            assertThat(used.get()).isTrue();
        }
        assertThat(uses(sold)).isEqualTo(1);
        long other = sell().get("id").asLong();
        assertThatThrownBy(() -> entitlements.useSession(other, session, user()))
            .isInstanceOf(PackageConflictException.class);
    }

    @Test
    void theLastSessionGoesToOneOfTwoThatEndTogether() throws Exception {
        packageId = packageOf(1);
        long sold = sell().get("id").asLong();
        long first = session(patient, "DONE", 0);
        long second = session(patient, "DONE", -1);
        int refused = 0;
        for (Future<Boolean> used : together(() -> entitlements.useSession(sold, first, user()),
                () -> entitlements.useSession(sold, second, user()))) {
            try {
                used.get();
            } catch (java.util.concurrent.ExecutionException e) {
                assertThat(e.getCause()).isInstanceOf(PackageConflictException.class);
                refused++;
            }
        }
        assertThat(refused).isEqualTo(1);
        assertThat(uses(sold)).isEqualTo(1);
    }

    @Test
    void aPackageIsNotUsedForAnotherPatientOutsideItsDaysOrBeforeTheEnd() throws Exception {
        long sold = sell().get("id").asLong();
        for (long session : new long[] {session(patient(unique()), "DONE", 0), session(patient, "DONE", 1),
            session(patient, "SCHEDULED", 0)}) {
            assertThatThrownBy(() -> entitlements.useSession(sold, session, user()))
                .isInstanceOf(PackageConflictException.class);
        }
        assertThat(uses(sold)).isZero();
    }

    /** Sessions used of 5, days since the sale, and the state that gives with "nearly used up" at 2 left. */
    @ParameterizedTest
    @CsvSource({"2,0,ACTIVE", "3,0,NEARLY_USED", "5,0,USED_UP", "0,29,ACTIVE", "0,30,EXPIRED", "5,30,USED_UP"})
    void theListShowsWhereAPackageStands(int used, int daysAgo, String state) throws Exception {
        long sold = sell().get("id").asLong();
        jdbc.update("UPDATE treatment.package_entitlement SET valid_from = valid_from - ?, valid_to = valid_to - ? "
            + "WHERE id = ?", daysAgo, daysAgo, sold);
        for (int i = 0; i < used; i++) {
            entitlements.useSession(sold, session(patient, "DONE", daysAgo - i), user());
        }
        assertThat(search(pid, null).get(0).get("state").asString()).isEqualTo(state);
        assertThat(search(pid, state).size()).isEqualTo(1);
        assertThat(search(pid, "CANCELLED").size()).isZero();
        assertThat(search("NOPE", null).size()).isZero();
    }

    @Test
    void cancellingAnUnusedPackageReversesItsCharge() throws Exception {
        long sold = sell().get("id").asLong();
        HttpResponse<String> cancelled = cancel(sold);
        assertThat(cancelled.statusCode()).as(cancelled.body()).isEqualTo(200);
        assertThat(JSON.readTree(cancelled.body()).get("state").asString()).isEqualTo("CANCELLED");
        assertThat(cancel(sold).statusCode()).isEqualTo(200);
        assertThat(charges()).containsExactly(new BigDecimal("42000.00"), new BigDecimal("-42000.00"));
        assertThat(audited("PACKAGE_CANCELLED", sold)).isEqualTo(1);
        long session = session(patient, "DONE", 0);
        assertThatThrownBy(() -> entitlements.useSession(sold, session, user()))
            .isInstanceOf(PackageConflictException.class);
        refused(send("POST", PATH + "/" + sold + "/cancel", CANCEL, "{\"reason\":\" \"}"), "reason", "NotBlank");
        assertThat(cancel(0).statusCode()).isEqualTo(404);
    }

    @Test
    void aUsedPackageIsNotCancelled() throws Exception {
        long sold = sell().get("id").asLong();
        entitlements.useSession(sold, session(patient, "PARTIAL", 0), user());
        assertThat(cancel(sold).statusCode()).isEqualTo(409);
        assertThat(charges()).hasSize(1);
    }

    @Test
    void cancellingEndsWithTheDaysTheAdminSet() throws Exception {
        long sold = sell().get("id").asLong();
        jdbc.update("UPDATE treatment.package_entitlement SET created_at = created_at - interval '8 days' WHERE id = ?",
            sold);
        assertThat(cancel(sold).statusCode()).isEqualTo(409);
        overrides.set(SettingKeys.LIMITS_PACKAGE_CANCEL_WINDOW, null);
        long fresh = sell().get("id").asLong();
        assertThat(cancel(fresh).statusCode()).isEqualTo(409);
        jdbc.update("UPDATE treatment.package_entitlement SET created_at = created_at + interval '1 day' WHERE id = ?",
            sold);
        overrides.set(SettingKeys.LIMITS_PACKAGE_CANCEL_WINDOW, "7");
        assertThat(cancel(sold).statusCode()).isEqualTo(200);
    }

    @Test
    void eachCallNeedsItsOwnFullKey() throws Exception {
        String sale = sale(visit, packageId, unique());
        for (String[] call : new String[][] {{"", sale}, {"/lookup", "{\"pid\":\"" + pid + "\"}"},
            {"/search", "{}"}, {"/1/cancel", "{\"reason\":\"Test\"}"}}) {
            String path = PATH + call[0];
            boolean cancels = call[0].endsWith("cancel");
            assertThat(send("POST", path, null, call[1]).statusCode()).as(path).isEqualTo(401);
            assertThat(send("POST", path, cancels ? SELL : CANCEL, call[1]).statusCode()).as(path).isEqualTo(403);
            if (!call[0].equals("/search")) {
                assertThat(send("POST", path, cancels ? "package.cancel:L" : "package.sell:L", call[1]).statusCode())
                    .as(path).isEqualTo(403);
            }
        }
        assertThat(charges()).isEmpty();
    }

    /** Whichever comes first wins: a package is never both cancelled and used. */
    @Test
    void cancellingAndUsingTogetherDoNotBothHappen() throws Exception {
        long sold = sell().get("id").asLong();
        long session = session(patient, "DONE", 0);
        int done = 0;
        for (Future<Boolean> result : together(() -> entitlements.useSession(sold, session, user()), () -> {
            entitlements.cancel(sold, "Test", user());
            return true;
        })) {
            try {
                result.get();
                done++;
            } catch (ExecutionException refused) {
                // The one that came second.
            }
        }
        assertThat(done).isEqualTo(1);
        boolean cancelled = jdbc.queryForObject("SELECT cancelled_at IS NOT NULL FROM treatment.package_entitlement "
            + "WHERE id = ?", Boolean.class, sold);
        assertThat(uses(sold)).isEqualTo(cancelled ? 0 : 1);
    }
}
