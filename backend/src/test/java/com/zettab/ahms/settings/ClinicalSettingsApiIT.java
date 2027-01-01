package com.zettab.ahms.settings;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** AHMS-144: a clinical value is used only after a second person with the clinical key approves it. */
class ClinicalSettingsApiIT extends SettingsItSupport {

    private static final String PATH = "/api/v1/clinical-settings";
    private static final String ROUNDS = SettingKeys.WARD_ROUND_TIMES;
    private static final String VITALS = SettingKeys.WARD_VITALS_INTERVAL;
    private static final String BOTH = ADMIN + "," + CLINICIAN;

    private HttpResponse<String> decide(String key, String decision, String user, String grants, long version)
            throws Exception {
        return send("POST", PATH + "/" + key + "/" + decision, user, grants, "{\"lockVersion\":" + version + "}");
    }

    private HttpResponse<String> approve(String key, String user) throws Exception {
        return decide(key, "approve", user, CLINICIAN, version(key));
    }

    private List<String> history(String key, String user) throws Exception {
        List<String> rows = new ArrayList<>();
        for (JsonNode h : json(send("GET", "/api/v1/admin/settings/" + key + "/history", user, ADMIN, null))) {
            if (h.get("changedBy").asString().equals(user)) {
                rows.add(h.get("action").asString() + " " + h.get("oldValue").asString("-") + " > "
                    + h.get("newValue").asString("-"));
            }
        }
        return rows;
    }

    @Test
    void notSignedInIs401AndAnAdminWithoutTheKeyIs403() throws Exception {
        assertThat(send("GET", PATH, null, null, null).statusCode()).isEqualTo(401);
        assertThat(decide(ROUNDS, "approve", null, null, 0).statusCode()).isEqualTo(401);
        for (String decision : List.of("approve", "reject")) {
            String user = newUser();
            assertThat(decide(ROUNDS, decision, user, ADMIN, version(ROUNDS)).statusCode()).isEqualTo(403);
            assertThat(auditRows(user)).extracting(r -> r.get("action")).containsExactly("ACCESS_REFUSED");
        }
        assertThat(send("GET", PATH, newUser(), ADMIN, null).statusCode()).isEqualTo(403);
        assertThat(stored("value", ROUNDS)).isNull();
    }

    @Test
    void theListShowsOnlyClinicalSettings() throws Exception {
        HttpResponse<String> response = send("GET", PATH, newUser(), CLINICIAN, null);
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(json(response).size()).isEqualTo(8);
        // AHMS-80: off and in force, so household measures stay hidden until a clinician turns them on.
        assertThat(row(response, "limits.household_measures_in_orders").get("value").asString()).isEqualTo("NO");
        assertThat(row(response, ROUNDS).get("pendingByMe").asBoolean()).isFalse();
        assertThat(row(response, ROUNDS).get("value").isNull()).isTrue();
        assertThat(row(response, VITALS).get("pendingValue").asString()).isEqualTo("4");
        assertThat(row(response, "ward.meal_times").get("pendingValue").isNull()).isTrue();
        // AHMS-69: no blood pressure limit is suggested; clinicians set them.
        for (String limit : List.of("systolic_min", "systolic_max", "diastolic_min", "diastolic_max")) {
            JsonNode row = row(response, "ward.heat_bp_" + limit);
            assertThat(row.get("value").isNull()).as(limit).isTrue();
            assertThat(row.get("pendingValue").isNull()).as(limit).isTrue();
        }
    }

    @Test
    void approvingPutsTheSeededValueInForce() throws Exception {
        String doctor = newUser();
        long version = version(ROUNDS);
        HttpResponse<String> response = approve(ROUNDS, doctor);
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(json(response).get("value").asString()).isEqualTo("06:00,10:00,14:00,18:00,22:00");
        assertThat(json(response).get("pendingValue").isNull()).isTrue();
        assertThat(json(response).get("pendingAt").isNull()).isTrue();
        assertThat(json(response).get("pendingByMe").asBoolean()).isFalse();
        assertThat(json(response).get("lockVersion").asLong()).isEqualTo(version + 1);
        assertThat(stored("updated_by", ROUNDS)).isEqualTo(doctor);
        assertThat(settings.times(ROUNDS)).isPresent();
        assertThat(history(ROUNDS, doctor)).containsExactly("APPROVED - > 06:00,10:00,14:00,18:00,22:00");
        assertThat(auditRows(doctor)).extracting(r -> r.get("action")).containsExactly("SETTING_APPROVED");
        assertThat(auditRows(doctor).get(0).get("details")).isEqualTo("{\"key\":\"" + ROUNDS + "\"}");
    }

    @Test
    void anAdminsChangeWaitsAndTheOldValueStaysInForce() throws Exception {
        String admin = newUser();
        approve(VITALS, newUser());
        HttpResponse<String> saved = save(admin, change(VITALS, "6"));
        assertThat(saved.statusCode()).isEqualTo(200);
        assertThat(row(saved, VITALS).get("value").asString()).isEqualTo("4");
        assertThat(row(saved, VITALS).get("pendingValue").asString()).isEqualTo("6");
        assertThat(row(saved, VITALS).get("pendingAt").isNull()).isFalse();
        assertThat(settings.integer(VITALS)).contains(4);
        assertThat(history(VITALS, admin)).containsExactly("PROPOSED 4 > 6");
        assertThat(auditRows(admin)).extracting(r -> r.get("action")).containsExactly("SETTING_PROPOSED");

        // Sending the waiting value again changes nothing.
        long version = version(VITALS);
        assertThat(save(newUser(), change(VITALS, "6")).statusCode()).isEqualTo(200);
        assertThat(version(VITALS)).isEqualTo(version);
        assertThat(stored("pending_by", VITALS)).isEqualTo(admin);

        assertThat(approve(VITALS, newUser()).statusCode()).isEqualTo(200);
        assertThat(settings.integer(VITALS)).contains(6);
    }

    @Test
    void nobodyApprovesTheirOwnProposal() throws Exception {
        String user = newUser();
        assertThat(send("PUT", "/api/v1/admin/settings", user, BOTH, changes(change(VITALS, "6"))).statusCode())
            .isEqualTo(200);
        assertThat(row(send("GET", PATH, user, CLINICIAN, null), VITALS).get("pendingByMe").asBoolean()).isTrue();
        HttpResponse<String> own = decide(VITALS, "approve", user, BOTH, version(VITALS));
        assertThat(own.statusCode()).isEqualTo(403);
        assertThat(own.body()).contains("\"code\":\"FORBIDDEN\"");
        assertThat(settings.integer(VITALS)).isEmpty();
        assertThat(stored("pending_value", VITALS)).isEqualTo("6");
        assertThat(auditRows(user)).extracting(r -> r.get("action"))
            .containsExactly("SETTING_PROPOSED", "ACCESS_REFUSED");
    }

    @Test
    void rejectingDropsTheProposalAndKeepsTheValue() throws Exception {
        String doctor = newUser();
        approve(VITALS, newUser());
        save(newUser(), change(VITALS, "8"));
        HttpResponse<String> response = decide(VITALS, "reject", doctor, CLINICIAN, version(VITALS));
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(json(response).get("value").asString()).isEqualTo("4");
        assertThat(json(response).get("pendingValue").isNull()).isTrue();
        assertThat(settings.integer(VITALS)).contains(4);
        assertThat(history(VITALS, doctor)).containsExactly("REJECTED 4 > 8");
        assertThat(auditRows(doctor)).extracting(r -> r.get("action")).containsExactly("SETTING_REJECTED");
    }

    @Test
    void aStaleVersionIs409SoADoctorApprovesExactlyWhatTheySaw() throws Exception {
        long seen = version(VITALS);
        save(newUser(), change(VITALS, "12"));
        assertThat(decide(VITALS, "approve", newUser(), CLINICIAN, seen).statusCode()).isEqualTo(409);
        assertThat(decide(VITALS, "reject", newUser(), CLINICIAN, seen).statusCode()).isEqualTo(409);
        assertThat(stored("value", VITALS)).isNull();
        assertThat(stored("pending_value", VITALS)).isEqualTo("12");
    }

    @Test
    void nothingPendingIs409AndAKeyThatIsNotClinicalIs404() throws Exception {
        String doctor = newUser();
        assertThat(approve("ward.meal_times", doctor).statusCode()).isEqualTo(409);
        assertThat(decide("ward.meal_times", "reject", doctor, CLINICIAN, version("ward.meal_times")).statusCode())
            .isEqualTo(409);
        assertThat(decide(SettingKeys.MONEY_TAX_RATE, "approve", doctor, CLINICIAN, 0).statusCode()).isEqualTo(404);
        assertThat(decide("no.such_key", "approve", doctor, CLINICIAN, 0).statusCode()).isEqualTo(404);
        assertThat(send("POST", PATH + "/" + VITALS + "/approve", doctor, CLINICIAN, "{}").statusCode())
            .isEqualTo(400);
        assertThat(auditRows(doctor)).isEmpty();
    }
}
