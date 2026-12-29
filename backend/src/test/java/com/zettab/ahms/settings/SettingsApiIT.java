package com.zettab.ahms.settings;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** AHMS-144: the admin settings API: access, validation, concurrency, history and audit. */
class SettingsApiIT extends SettingsItSupport {

    private static final String PATH = "/api/v1/admin/settings";
    private static final String TAX = SettingKeys.MONEY_TAX_RATE;
    private static final String IDLE = SettingKeys.SECURITY_IDLE_TIMEOUT;

    @Test
    void notSignedInIs401() throws Exception {
        assertThat(send("GET", PATH, null, null, null).statusCode()).isEqualTo(401);
        assertThat(send("PUT", PATH, null, null, changes(change(TAX, "5"))).statusCode()).isEqualTo(401);
        assertThat(send("GET", PATH + "/" + TAX + "/history", null, null, null).statusCode()).isEqualTo(401);
    }

    @Test
    void withoutSettingsEditIs403AndAuditedOnce() throws Exception {
        for (String[] call : new String[][] {
                {"GET", PATH, null}, {"PUT", PATH, changes(change(TAX, "5"))}, {"GET", PATH + "/" + TAX + "/history", null}}) {
            String user = newUser();
            assertThat(send(call[0], call[1], user, CLINICIAN, call[2]).statusCode()).isEqualTo(403);
            assertThat(auditRows(user)).extracting(r -> r.get("action")).containsExactly("ACCESS_REFUSED");
        }
        assertThat(stored("value", TAX)).isEqualTo("0");
    }

    @Test
    void theListIsOrderedByGroupAndCarriesEverythingTheScreenNeeds() throws Exception {
        HttpResponse<String> response = send("GET", PATH, newUser(), ADMIN, null);
        assertThat(response.statusCode()).isEqualTo(200);
        List<String> groups = new ArrayList<>();
        for (JsonNode row : json(response)) {
            groups.add(row.get("group").asString());
        }
        assertThat(groups.stream().distinct()).containsExactly(
            "HOSPITAL", "MONEY", "SECURITY", "WARD", "LIMITS", "OFFLINE");
        assertThat(json(response).get(0).get("key").asString()).isEqualTo("hospital.name");

        JsonNode tax = row(response, TAX);
        assertThat(tax.get("type").asString()).isEqualTo("DECIMAL");
        assertThat(tax.get("value").asString()).isEqualTo("0");
        assertThat(tax.get("unit").asString()).isEqualTo("PERCENT");
        assertThat(tax.get("min").asInt()).isZero();
        assertThat(tax.get("max").asInt()).isEqualTo(100);
        assertThat(tax.get("choices").isEmpty()).isTrue();
        assertThat(tax.get("labels").get("en").asString()).isEqualTo("Tax rate");
        assertThat(tax.get("labels").get("si").asString()).isNotBlank();
        assertThat(tax.get("labels").get("ta").asString()).isNotBlank();
        assertThat(tax.get("requiresClinicalApproval").asBoolean()).isFalse();
        for (String missing : List.of("pendingValue", "pendingAt", "updatedAt")) {
            assertThat(tax.has(missing)).as(missing).isTrue();
            assertThat(tax.get(missing).isNull()).as(missing).isTrue();
        }
        assertThat(tax.has("pendingByMe")).isFalse();
        assertThat(row(response, "security.mfa").get("choices").size()).isEqualTo(3);
        assertThat(row(response, "hospital.name").get("value").isNull()).isTrue();
        assertThat(row(response, "ward.round_times").get("pendingValue").asString()).startsWith("06:00");
    }

    @Test
    void aChangeIsSavedInPlainFormWithHistoryAndOneAuditRowPerSetting() throws Exception {
        String user = newUser();
        long version = version(TAX);
        HttpResponse<String> response = save(user, change(TAX, " 12.50 "), change(IDLE, "20"));
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(row(response, TAX).get("value").asString()).isEqualTo("12.5");
        assertThat(row(response, TAX).get("lockVersion").asLong()).isEqualTo(version + 1);
        assertThat(row(response, TAX).get("updatedAt").isNull()).isFalse();
        assertThat(row(response, IDLE).get("value").asString()).isEqualTo("20");
        assertThat(stored("updated_by", TAX)).isEqualTo(user);
        assertThat(settings.integer(IDLE)).contains(20);

        List<Map<String, Object>> rows = auditRows(user);
        assertThat(rows).extracting(r -> r.get("action")).containsExactly("SETTING_CHANGED", "SETTING_CHANGED");
        assertThat(rows).extracting(r -> r.get("entity_id")).containsExactly(TAX, IDLE);
        assertThat(rows.get(0).get("details")).isEqualTo("{\"key\":\"" + TAX + "\"}");
        assertThat((String) rows.get(0).get("before_hash")).matches("[0-9a-f]{64}");
        assertThat((String) rows.get(0).get("after_hash")).matches("[0-9a-f]{64}")
            .isNotEqualTo(rows.get(0).get("before_hash"));

        HttpResponse<String> history = send("GET", PATH + "/" + TAX + "/history", user, ADMIN, null);
        assertThat(history.statusCode()).isEqualTo(200);
        JsonNode newest = json(history).get(0);
        assertThat(newest.get("action").asString()).isEqualTo("CHANGED");
        assertThat(newest.get("oldValue").asString()).isEqualTo("0");
        assertThat(newest.get("newValue").asString()).isEqualTo("12.5");
        assertThat(newest.get("changedBy").asString()).isEqualTo(user);
        assertThat(newest.get("changedAt").asString()).isNotBlank();
    }

    @Test
    void historyIsNewestFirstAndAtMostAHundredRows() throws Exception {
        String user = newUser();
        jdbc.update("INSERT INTO core.setting_history (setting_id, action, new_value, changed_by) "
            + "SELECT s.id, 'CHANGED', n::text, ? FROM core.setting s, generate_series(1, 101) n "
            + "WHERE s.setting_key = ?", Long.parseLong(user), IDLE);
        JsonNode history = json(send("GET", PATH + "/" + IDLE + "/history", user, ADMIN, null));
        assertThat(history.size()).isEqualTo(100);
        assertThat(history.get(0).get("newValue").asString()).isEqualTo("101");
        assertThat(history.get(99).get("newValue").asString()).isEqualTo("2");
        assertThat(send("GET", PATH + "/no.such_key/history", user, ADMIN, null).statusCode()).isEqualTo(404);
    }

    @Test
    void anUnchangedValueDoesNothing() throws Exception {
        String user = newUser();
        long version = version(TAX);
        assertThat(save(user, change(TAX, "0.00")).statusCode()).isEqualTo(200);
        assertThat(version(TAX)).isEqualTo(version);
        assertThat(auditRows(user)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM core.setting_history WHERE changed_by = ?", Integer.class,
            Long.parseLong(user))).isZero();
    }

    @Test
    void eachBrokenRuleIs400NamingTheKeyAndNeverTheValue() throws Exception {
        String[][] cases = {
            {TAX, "101", "Range"},
            {TAX, "secret-rate", "SettingNumber"},
            {"hospital.phone", "0".repeat(41), "Size"},
            {"hospital.email", "not-an-email", "Email"},
            {"security.mfa", "SOMETIMES", "UnknownCode"},
            {"ward.meal_times", "13:00,08:00", "SettingTimes"},
            {"hospital.logo", "picture.png", "SettingNotEditable"},
            {TAX, "  ", "NotBlank"},
            {TAX, null, "NotBlank"},
        };
        String user = newUser();
        for (String[] c : cases) {
            HttpResponse<String> response = save(user, change(c[0], c[1]));
            assertThat(response.statusCode()).as(c[2]).isEqualTo(400);
            assertThat(response.body()).contains("\"code\":\"VALIDATION_FAILED\"")
                .contains("\"field\":\"" + c[0] + "\"").contains("\"validation." + c[2] + "\"");
            if (c[1] != null && !c[1].isBlank()) {
                // The trace id is random hex and may hold the digits of a rejected value by chance.
                assertThat(response.body().replaceFirst("\"traceId\":\"[0-9a-f]+\"", "")).doesNotContain(c[1]);
            }
        }
        HttpResponse<String> unknown = send("PUT", PATH, user, ADMIN,
            changes("{\"key\":\"no.such_key\",\"value\":\"1\",\"lockVersion\":0}"));
        assertThat(unknown.statusCode()).isEqualTo(400);
        assertThat(unknown.body()).contains("\"field\":\"no.such_key\"").contains("validation.UnknownCode");
        assertThat(auditRows(user)).isEmpty();
    }

    @Test
    void aBadRequestShapeIs400() throws Exception {
        String user = newUser();
        for (String body : List.of("{\"changes\":[]}", "{}", "{\"changes\":[null]}",
                "{\"changes\":[{\"key\":\"" + TAX + "\",\"value\":\"1\"}]}",
                "{\"changes\":[{\"value\":\"1\",\"lockVersion\":0}]}")) {
            HttpResponse<String> response = send("PUT", PATH, user, ADMIN, body);
            assertThat(response.statusCode()).as(body).isEqualTo(400);
            assertThat(response.body()).as(body).contains("VALIDATION_FAILED");
        }
        HttpResponse<String> twice = save(user, change(TAX, "1"), change(TAX, "2"));
        assertThat(twice.statusCode()).isEqualTo(400);
        assertThat(twice.body()).contains("\"field\":\"" + TAX + "\"");
        assertThat(stored("value", TAX)).isEqualTo("0");
    }

    @Test
    void aBatchWithOneBadOrStaleEntryChangesNothing() throws Exception {
        String user = newUser();
        assertThat(save(user, change(TAX, "5"), change(IDLE, "0")).statusCode()).isEqualTo(400);
        String stale = "{\"key\":\"" + IDLE + "\",\"value\":\"30\",\"lockVersion\":" + (version(IDLE) + 1) + "}";
        HttpResponse<String> conflict = save(user, change(TAX, "5"), stale);
        assertThat(conflict.statusCode()).isEqualTo(409);
        assertThat(conflict.body()).contains("\"code\":\"CONFLICT\"");
        assertThat(stored("value", TAX)).isEqualTo("0");
        assertThat(stored("value", IDLE)).isEqualTo("15");
        assertThat(auditRows(user)).isEmpty();
    }

    @Test
    void aSecondSaveWithTheOldVersionIs409() throws Exception {
        String user = newUser();
        String first = change(TAX, "5");
        String second = change(TAX, "6");
        assertThat(save(user, first).statusCode()).isEqualTo(200);
        assertThat(save(user, second).statusCode()).isEqualTo(409);
        assertThat(stored("value", TAX)).isEqualTo("5");
    }

    @Test
    void twoAdminsSavingTheSameSettingsInOppositeOrderNeverDeadlock() throws Exception {
        String one = newUser();
        String two = newUser();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 15; round++) {
                String a = String.valueOf(20 + round * 2);
                String b = String.valueOf(21 + round * 2);
                String[] forwards = {change(TAX, String.valueOf(round + 1)), change(IDLE, a)};
                String[] backwards = {change(IDLE, b), change(TAX, String.valueOf(round + 50))};
                List<Callable<Integer>> calls = List.of(
                    () -> save(one, forwards).statusCode(), () -> save(two, backwards).statusCode());
                List<Integer> statuses = new ArrayList<>();
                for (Future<Integer> f : pool.invokeAll(calls)) {
                    statuses.add(f.get());
                }
                assertThat(statuses).containsOnly(200, 409).contains(200);
            }
        } finally {
            pool.shutdownNow();
        }
    }
}
