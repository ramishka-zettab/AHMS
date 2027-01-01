package com.zettab.ahms.treatment;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.billing.PayerType;
import com.zettab.ahms.numbering.NumberSequenceService;
import com.zettab.ahms.settings.SettingKeys;
import com.zettab.ahms.settings.SettingOverrides;
import com.zettab.ahms.settings.SettingsService;
import java.net.http.HttpResponse;
import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** A paying patient and the signed-in therapist, for the tests of recording sessions (AHMS-69). */
abstract class SessionItSupport extends PackageItSupport {

    static final String RECORD = "therapy.session.record:L";
    static final String PATH = "/api/v1/treatment/sessions/";
    private static final List<String> WINDOW = List.of(SettingKeys.WARD_HEAT_BP_SYSTOLIC_MIN,
        SettingKeys.WARD_HEAT_BP_SYSTOLIC_MAX, SettingKeys.WARD_HEAT_BP_DIASTOLIC_MIN,
        SettingKeys.WARD_HEAT_BP_DIASTOLIC_MAX);

    @Autowired
    SettingsService settings;

    @Autowired
    EntitlementService entitlements;

    SettingOverrides overrides;
    String pid;
    long patient;
    long therapy;
    long therapist;

    @Autowired
    SessionRecordService records;

    @BeforeEach
    void sessionFixture() throws Exception {
        overrides = new SettingOverrides(jdbc, settings);
        overrides.set(SettingKeys.LIMITS_PACKAGE_VALIDITY, "30");
        window(null, null, null, null);
        pid = unique();
        patient = patient(pid);
        therapy = therapy(false);
        therapist = id("INSERT INTO treatment.therapist_profile (user_id, gender_code) VALUES (?, 'M')",
            Long.valueOf(user()));
    }

    @AfterEach
    void restoreSettings() {
        overrides.close();
    }

    /** Invented limits, in the order of the settings. */
    void window(String... values) {
        for (int i = 0; i < values.length; i++) {
            overrides.set(WINDOW.get(i), values[i]);
        }
    }

    /** A therapy that costs 1500.00. */
    long therapy(boolean usesHeat) throws Exception {
        return id("INSERT INTO treatment.therapy (name_en, duration_minutes, room_type_code, staff_count, "
            + "price_item_id, uses_heat) VALUES (?, 60, 'TEST', 1, ?, ?)", unique(), priceItem("THERAPY", "1500.00"),
            usesHeat);
    }

    /** Booked for the signed-in therapist. */
    long session(Long planLine, int daysFromNow, int hour) {
        long id = id("INSERT INTO treatment.therapy_session (patient_id, therapy_id, plan_line_id, room_id, "
                + "starts_at, duration_minutes, buffer_minutes, created_by) VALUES (?, ?, ?, ?, ?, 60, 0, 'test')",
            patient, therapy, planLine, room(), Timestamp.from(today().plusDays(daysFromNow).atTime(hour, 0)
                .atZone(NumberSequenceService.HOSPITAL_ZONE).toInstant()));
        jdbc.update("INSERT INTO treatment.session_therapist (session_id, therapist_id, busy) "
            + "SELECT id, ?, busy FROM treatment.therapy_session WHERE id = ?", therapist, id);
        return id;
    }

    long soldPackage(int sessions) throws Exception {
        return entitlements.sell(new PackageSale(patient, visit(patient, "PAYING", 0), null, PayerType.PAYING,
            packageOf(sessions), unique(), user())).id();
    }

    /** The line of a plan that uses this package. */
    long planLine(long entitlement) throws Exception {
        ObjectNode plan = JSON.createObjectNode().put("startDate", today().toString())
            .put("entitlementId", entitlement);
        plan.putArray("lines").addObject().put("therapyId", therapy).put("fromDay", 1).put("toDay", 3)
            .put("frequency", "DAILY").put("time", "08:00");
        ObjectNode request = JSON.createObjectNode().put("pid", pid).put("requestKey", unique());
        request.set("plan", plan);
        HttpResponse<String> made = send("POST", "/api/v1/treatment/plans", "treatment.plan.manage:F",
            request.toString());
        assertThat(made.statusCode()).as(made.body()).isEqualTo(201);
        return JSON.readTree(made.body()).get("versions").get(0).get("lines").get(0).get("id").asLong();
    }

    /** Every check in use ticked. */
    /** A second therapist of the session starts it. */
    void startedByColleague(long session) {
        long colleague = id("INSERT INTO core.app_user (username, display_name) VALUES (?, 'Colleague')",
            unique().toLowerCase());
        long profile = id("INSERT INTO treatment.therapist_profile (user_id, gender_code) VALUES (?, 'M')", colleague);
        jdbc.update("INSERT INTO treatment.session_therapist (session_id, therapist_id, busy) "
            + "SELECT id, ?, busy FROM treatment.therapy_session WHERE id = ?", profile, session);
        records.start(session, JSON.treeToValue(startBody(120, 80), StartSessionRequest.class),
            String.valueOf(colleague), "session-it");
    }

    ObjectNode startBody(int systolic, int diastolic) {
        ObjectNode body = JSON.createObjectNode().put("systolic", systolic).put("diastolic", diastolic);
        ArrayNode checks = body.putArray("preChecks");
        jdbc.queryForList("SELECT i.code FROM core.ref_item i JOIN core.ref_list l ON l.id = i.list_id "
            + "WHERE l.list_key = 'session_pre_check' AND i.active", String.class).forEach(checks::add);
        return body;
    }

    static ObjectNode endBody(String outcome, String reason) {
        return JSON.createObjectNode().put("outcome", outcome).put("reasonCode", reason);
    }

    /** An end that says which state the therapist saw. */
    static ObjectNode endBody(String outcome, String reason, String from) {
        return endBody(outcome, reason).put("from", from);
    }

    String status(long session) {
        return jdbc.queryForObject("SELECT status FROM treatment.therapy_session WHERE id = ?", String.class, session);
    }

    List<Map<String, Object>> charges(long session) {
        return jdbc.queryForList("SELECT * FROM billing.charge WHERE source_module = 'treatment' "
            + "AND idempotency_key = ?", "treatment-session-" + session);
    }

    int uses(long session) {
        return jdbc.queryForObject("SELECT count(*) FROM treatment.entitlement_usage WHERE session_id = ?",
            Integer.class, session);
    }
}
