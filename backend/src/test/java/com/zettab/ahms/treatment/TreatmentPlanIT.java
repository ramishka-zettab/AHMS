package com.zettab.ahms.treatment;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.billing.PayerType;
import com.zettab.ahms.settings.SettingKeys;
import com.zettab.ahms.settings.SettingOverrides;
import com.zettab.ahms.settings.SettingsService;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** AHMS-61: plans are entered, versioned on change and compared with the package. */
class TreatmentPlanIT extends PackageItSupport {

    private static final String PATH = "/api/v1/treatment/plans";
    private static final String MANAGE = "treatment.plan.manage:F";

    @Autowired
    SettingsService settings;

    @Autowired
    EntitlementService entitlements;

    private SettingOverrides overrides;
    private String pid;
    private long patient;
    private long therapy;

    @BeforeEach
    void setUp() {
        overrides = new SettingOverrides(jdbc, settings);
        overrides.set(SettingKeys.LIMITS_PACKAGE_VALIDITY, "30");
        overrides.set(SettingKeys.LIMITS_PACKAGE_CANCEL_WINDOW, "7");
        pid = unique();
        patient = patient(pid);
        therapy = therapy();
    }

    @AfterEach
    void tearDown() {
        overrides.close();
    }

    private long therapy() {
        return id("INSERT INTO treatment.therapy (name_en, duration_minutes, room_type_code, staff_count, "
            + "price_item_id) VALUES (?, 60, 'TEST', 1, ?)", unique(),
            id("INSERT INTO billing.price_item (category, name_en, created_by) VALUES ('THERAPY', ?, 'test')",
                unique()));
    }

    private long sell(long ofPatient, int sessions) throws Exception {
        // A patient has at most one open visit a day, so a second sale is made at the same one.
        long visit = jdbc.queryForList("SELECT id FROM opd.visit WHERE patient_id = ?", Long.class, ofPatient)
            .stream().findFirst().orElseGet(() -> visit(ofPatient, "PAYING", 0));
        return entitlements.sell(new PackageSale(ofPatient, visit, null, PayerType.PAYING, packageOf(sessions),
            unique(), user())).id();
    }

    private ObjectNode details(int toDay, Long entitlement) {
        ObjectNode plan = JSON.createObjectNode().put("startDate", today().toString());
        plan.put("entitlementId", entitlement);
        plan.putArray("lines").addObject().put("therapyId", therapy).put("fromDay", 1).put("toDay", toDay)
            .put("frequency", "DAILY").put("time", "09:30");
        return plan;
    }

    private String creation(ObjectNode plan, String key) {
        ObjectNode body = JSON.createObjectNode().put("pid", pid).put("requestKey", key);
        body.set("plan", plan);
        return body.toString();
    }

    private String changing(ObjectNode plan, int version) {
        ObjectNode body = JSON.createObjectNode().put("version", version);
        body.set("plan", plan);
        return body.toString();
    }

    private HttpResponse<String> create(ObjectNode plan) throws Exception {
        return send("POST", PATH, MANAGE, creation(plan, unique()));
    }

    private JsonNode created(ObjectNode plan) throws Exception {
        HttpResponse<String> response = create(plan);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return JSON.readTree(response.body());
    }

    private JsonNode lookup() throws Exception {
        HttpResponse<String> found = send("POST", PATH + "/lookup", MANAGE, "{\"pid\":\"" + pid + "\"}");
        assertThat(found.statusCode()).as(found.body()).isEqualTo(200);
        return JSON.readTree(found.body());
    }

    @Test
    void aPlanIsEnteredAndComparedWithItsPackage() throws Exception {
        long sold = sell(patient, 2);
        JsonNode plan = created(details(3, sold));
        JsonNode line = plan.get("versions").get(0).get("lines").get(0);
        assertThat(line.get("therapyId").asLong()).isEqualTo(therapy);
        assertThat(line.get("toDay").asInt()).isEqualTo(3);
        assertThat(line.get("frequency").asString()).isEqualTo("DAILY");
        assertThat(line.get("time").asString()).startsWith("09:30");
        assertThat(plan.get("comparison").get("plannedDays").asInt()).isEqualTo(3);
        assertThat(plan.get("comparison").get("separateDays").asInt()).isEqualTo(1);
        assertThat(plan.get("comparison").get("days").findValuesAsString("state"))
            .containsExactly("IN_PACKAGE", "IN_PACKAGE", "SEPARATE");
        assertThat(audited("TREATMENT_PLAN_CREATED", plan.get("id").asLong())).isEqualTo(1);

        entitlements.useSession(sold, id("INSERT INTO treatment.therapy_session (patient_id, therapy_id, room_id, "
            + "starts_at, duration_minutes, buffer_minutes, status, created_by) VALUES (?, ?, ?, now(), 60, 0, 'DONE', "
            + "'test')", patient, therapy, room()),
            user());
        JsonNode found = lookup();
        assertThat(found.get("plans").get(0).get("comparison").get("days").findValuesAsString("state"))
            .containsExactly("USED", "IN_PACKAGE", "SEPARATE");
        assertThat(found.get("packages").get(0).get("sessionsUsed").asInt()).isEqualTo(1);
    }

    @Test
    void theLookupGivesWhatAPlanCanUse() throws Exception {
        long sold = sell(patient, 2);
        entitlements.cancel(sell(patient, 2), "Test", user());
        long retired = therapy();
        jdbc.update("UPDATE treatment.therapy SET active = false WHERE id = ?", retired);
        JsonNode found = lookup();
        assertThat(found.get("patientName").asString()).isEqualTo("Test");
        assertThat(found.get("admissionNo").isNull()).isTrue();
        assertThat(found.get("packages").findValuesAsString("id")).containsExactly(String.valueOf(sold));
        assertThat(found.get("therapies").findValuesAsString("id")).contains(String.valueOf(therapy))
            .doesNotContain(String.valueOf(retired));
        assertThat(audited("PATIENT_RECORD_VIEWED", patient)).isEqualTo(1);
        assertThat(send("POST", PATH + "/lookup", MANAGE, "{\"pid\":\"NOPE\"}").statusCode()).isEqualTo(404);
    }

    @Test
    void aPlanBelongsToTheOpenAdmission() throws Exception {
        String admissionNo = unique();
        id("INSERT INTO ipd.admission (admission_no, patient_id, doctor_id, ward_type, admitted_at, created_by) "
            + "VALUES (?, ?, ?, 'PAYING', now(), 'test')", admissionNo, patient, doctor());
        assertThat(lookup().get("admissionNo").asString()).isEqualTo(admissionNo);
        assertThat(created(details(1, null)).get("admissionNo").asString()).isEqualTo(admissionNo);
    }

    @Test
    void aChangeAddsAVersionAndKeepsTheEarlierOne() throws Exception {
        long id = created(details(3, null)).get("id").asLong();
        HttpResponse<String> changed = send("PUT", PATH + "/" + id, MANAGE, changing(details(5, null), 1));
        assertThat(changed.statusCode()).as(changed.body()).isEqualTo(200);
        JsonNode versions = JSON.readTree(changed.body()).get("versions");
        assertThat(versions.findValuesAsString("version")).containsExactly("2", "1");
        assertThat(versions.get(0).get("lines").get(0).get("toDay").asInt()).isEqualTo(5);
        assertThat(versions.get(1).get("lines").get(0).get("toDay").asInt()).isEqualTo(3);
        assertThat(audited("TREATMENT_PLAN_CHANGED", id)).isEqualTo(1);

        assertThat(send("PUT", PATH + "/" + id, MANAGE, changing(details(7, null), 1)).statusCode()).isEqualTo(409);
        assertThat(send("PUT", PATH + "/0", MANAGE, changing(details(7, null), 1)).statusCode()).isEqualTo(404);
    }

    @Test
    void theSameRequestMakesOnePlan() throws Exception {
        String key = unique();
        String body = creation(details(3, null), key);
        long id = JSON.readTree(send("POST", PATH, MANAGE, body).body()).get("id").asLong();
        HttpResponse<String> again = send("POST", PATH, MANAGE, body);
        assertThat(again.statusCode()).isEqualTo(201);
        assertThat(JSON.readTree(again.body()).get("id").asLong()).isEqualTo(id);
        assertThat(send("POST", PATH, MANAGE, creation(details(4, null), key)).statusCode()).isEqualTo(409);
        assertThat(lookup().get("plans").size()).isEqualTo(1);
    }

    @Test
    void whatAPlanCannotHoldIsRefused() throws Exception {
        ObjectNode plan = details(3, null);
        ObjectNode line = (ObjectNode) plan.get("lines").get(0);
        line.put("fromDay", 4);
        refused(create(plan), "plan.lines[0].toDay", "DayOrder");
        line.put("fromDay", 0);
        refused(create(plan), "plan.lines[0].fromDay", "Range");
        line.put("fromDay", 1).put("therapyId", 0);
        refused(create(plan), "plan.lines[0].therapyId", "Unknown");
        plan.putArray("lines");
        refused(create(plan), "plan.lines", "NotEmpty");
        refused(create(details(3, sell(patient(unique()), 1))), "plan.entitlementId", "Unknown");
        long cancelled = sell(patient, 1);
        entitlements.cancel(cancelled, "Test", user());
        refused(create(details(3, cancelled)), "plan.entitlementId", "Unknown");
        pid = "NOPE";
        refused(create(details(3, null)), "pid", "Unknown");
    }

    /** A plan must stay changeable after its therapy was retired or its package cancelled. */
    @Test
    void aPlanKeepsWhatWasRetiredLater() throws Exception {
        long sold = sell(patient, 2);
        long id = created(details(2, sold)).get("id").asLong();
        jdbc.update("UPDATE treatment.therapy SET active = false WHERE id = ?", therapy);
        entitlements.cancel(sold, "Test", user());
        HttpResponse<String> changed = send("PUT", PATH + "/" + id, MANAGE, changing(details(3, sold), 1));
        assertThat(changed.statusCode()).as(changed.body()).isEqualTo(200);
        assertThat(JSON.readTree(changed.body()).get("comparison").get("separateDays").asInt()).isEqualTo(3);
        refused(create(details(1, null)), "plan.lines[0].therapyId", "Unknown");
    }

    @Test
    void onlyAFullGrantOpensThePlans() throws Exception {
        String plan = creation(details(1, null), unique());
        for (String[] call : new String[][] {{"POST", PATH, plan}, {"POST", PATH + "/lookup", "{\"pid\":\"x\"}"},
            {"PUT", PATH + "/1", changing(details(1, null), 1)}}) {
            assertThat(send(call[0], call[1], null, call[2]).statusCode()).as(call[1]).isEqualTo(401);
            assertThat(send(call[0], call[1], "patient.view:F", call[2]).statusCode()).as(call[1]).isEqualTo(403);
            assertThat(send(call[0], call[1], "treatment.plan.manage:L", call[2]).statusCode()).as(call[1])
                .isEqualTo(403);
        }
    }

    @Test
    void twoPlansDoNotBothGetTheSessionsOfOnePackage() throws Exception {
        long sold = sell(patient, 2);
        long first = created(details(2, sold)).get("id").asLong();
        ObjectNode later = details(2, sold).put("startDate", today().plusDays(2).toString());
        assertThat(created(later).get("comparison").get("separateDays").asInt()).isEqualTo(2);
        // The first plan is now longer, so its version in force takes a later day too.
        assertThat(send("PUT", PATH + "/" + first, MANAGE, changing(details(3, sold), 1)).statusCode()).isEqualTo(200);
        for (JsonNode plan : lookup().get("plans")) {
            assertThat(plan.get("comparison").get("separateDays").asInt())
                .isEqualTo(plan.get("id").asLong() == first ? 1 : 2);
        }
    }

    @Test
    void aPlanStartsWithinAYear() throws Exception {
        refused(create(details(1, null).put("startDate", today().plusDays(366).toString())), "plan.startDate",
            "StartTooFar");
        refused(create(details(1, null).put("startDate", today().minusDays(366).toString())), "plan.startDate",
            "StartTooFar");
        created(details(1, null).put("startDate", today().plusDays(365).toString()));
        // An old plan can still be changed while its start stays.
        String old = today().minusDays(400).toString();
        id("WITH p AS (INSERT INTO treatment.treatment_plan (patient_id, request_key, created_by) VALUES (?, ?, 'test') "
            + "RETURNING id), v AS (INSERT INTO treatment.treatment_plan_version (plan_id, version, start_date, "
            + "created_by) SELECT id, 1, ?::date, 'test' FROM p RETURNING plan_id) INSERT INTO "
            + "treatment.treatment_plan_line (plan_id, version, therapy_id, from_day, to_day, frequency, start_time) "
            + "SELECT plan_id, 1, ?, 1, 1, 'DAILY', TIME '09:00' FROM v", patient, unique(), old, therapy);
        long plan = jdbc.queryForObject("SELECT plan_id FROM treatment.treatment_plan_version WHERE start_date = ?::date "
            + "ORDER BY plan_id DESC LIMIT 1", Long.class, old);
        HttpResponse<String> changed = send("PUT", PATH + "/" + plan, MANAGE,
            changing(details(2, null).put("startDate", old), 1));
        assertThat(changed.statusCode()).as(changed.body()).isEqualTo(200);
    }

    @Test
    void twoTriesTogetherMakeOnePlanAndTwoChangesMakeOneVersion() throws Exception {
        String body = creation(details(2, null), unique());
        List<Long> made = new ArrayList<>();
        for (Future<HttpResponse<String>> tried : together(() -> send("POST", PATH, MANAGE, body),
                () -> send("POST", PATH, MANAGE, body))) {
            assertThat(tried.get().statusCode()).as(tried.get().body()).isEqualTo(201);
            made.add(JSON.readTree(tried.get().body()).get("id").asLong());
        }
        assertThat(made.get(0)).isEqualTo(made.get(1));
        String path = PATH + "/" + made.get(0);
        List<Integer> answers = new ArrayList<>();
        for (Future<HttpResponse<String>> tried : together(
                () -> send("PUT", path, MANAGE, changing(details(3, null), 1)),
                () -> send("PUT", path, MANAGE, changing(details(4, null), 1)))) {
            answers.add(tried.get().statusCode());
        }
        assertThat(answers).containsExactlyInAnyOrder(200, 409);
        assertThat(lookup().get("plans").get(0).get("versions")).hasSize(2);
    }
}
