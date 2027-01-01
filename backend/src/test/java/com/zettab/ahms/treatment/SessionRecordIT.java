package com.zettab.ahms.treatment;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.settings.SettingKeys;
import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.node.ObjectNode;

/** AHMS-69: starting and ending a session, one test per rule. Blood pressure limits here are invented. */
class SessionRecordIT extends SessionItSupport {

    private HttpResponse<String> start(long id, ObjectNode body) throws Exception {
        return send("POST", PATH + id + "/start", RECORD, body.toString());
    }

    private HttpResponse<String> end(long id, String outcome, String reason) throws Exception {
        return send("POST", PATH + id + "/end", RECORD, endBody(outcome, reason).toString());
    }

    private static void ok(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(204);
    }

    private long started(Long planLine, int hour) throws Exception {
        long id = session(planLine, 0, hour);
        ok(start(id, startBody(120, 80)));
        return id;
    }

    /** SC12: a plan, and a package session used once. */
    @Test
    void aCompletedSessionOfThePlanUsesThePackageOnceAndSendsNoCharge() throws Exception {
        long sold = soldPackage(3);
        long id = started(planLine(sold), 8);
        assertThat(status(id)).isEqualTo("IN_PROGRESS");
        ok(end(id, "DONE", null));
        ok(end(id, "DONE", null));
        assertThat(status(id)).isEqualTo("DONE");
        assertThat(uses(id)).isEqualTo(1);
        assertThat(charges(id)).isEmpty();
        assertThat(entitlements.ofPatient(patient).getFirst().sessionsUsed()).isEqualTo(1);
        assertThat(audited("THERAPY_SESSION_STARTED", id)).isEqualTo(1);
        assertThat(audited("THERAPY_SESSION_DONE", id)).isEqualTo(1);
    }

    @Test
    void aPartialSessionUsesThePackageAndASkippedOneDoesNot() throws Exception {
        long line = planLine(soldPackage(3));
        long partial = started(line, 8);
        refused(end(partial, "PARTIAL", null), "reasonCode", "UnknownCode");
        refused(end(partial, "PARTIAL", "NOPE"), "reasonCode", "UnknownCode");
        ok(end(partial, "PARTIAL", "PATIENT_UNWELL"));
        assertThat(uses(partial)).isEqualTo(1);
        long skipped = started(line, 10);
        ok(send("POST", PATH + skipped + "/end", RECORD,
            endBody("SKIPPED", "PATIENT_REFUSED", "IN_PROGRESS").toString()));
        assertThat(status(skipped)).isEqualTo("SKIPPED");
        assertThat(uses(skipped)).isZero();
        assertThat(charges(skipped)).isEmpty();
    }

    /** Another therapist started it while this screen still showed it as scheduled. */
    @Test
    void aSkipThatDoesNotKnowTheSessionIsRunningIsRefused() throws Exception {
        long id = session(null, 0, 8);
        startedByColleague(id);
        for (ObjectNode stale : List.of(endBody("SKIPPED", "PATIENT_REFUSED", "SCHEDULED"),
                endBody("SKIPPED", "PATIENT_REFUSED"))) {
            assertThat(send("POST", PATH + id + "/end", RECORD, stale.toString()).statusCode()).isEqualTo(409);
        }
        assertThat(status(id)).isEqualTo("IN_PROGRESS");
        ObjectNode knowing = endBody("SKIPPED", "PATIENT_REFUSED", "IN_PROGRESS");
        ok(send("POST", PATH + id + "/end", RECORD, knowing.toString()));
        ok(send("POST", PATH + id + "/end", RECORD, knowing.toString()));
        assertThat(status(id)).isEqualTo("SKIPPED");
    }

    /** SC16: an individual session is billed once, at the price of its day, on the visit of that day. */
    @Test
    void aSessionWithoutAPackageSendsOneChargeHoweverOftenItIsEnded() throws Exception {
        long visit = visit(patient, "PAYING", 0);
        long id = started(null, 8);
        ObjectNode body = endBody("DONE", null);
        CyclicBarrier together = new CyclicBarrier(2);
        try (ExecutorService threads = Executors.newFixedThreadPool(2)) {
            Callable<Integer> click = () -> {
                together.await();
                return send("POST", PATH + id + "/end", RECORD, body.toString()).statusCode();
            };
            for (Future<Integer> answer : threads.invokeAll(List.of(click, click))) {
                assertThat(answer.get()).isEqualTo(204);
            }
        }
        assertThat(charges(id)).hasSize(1);
        Map<String, Object> charge = charges(id).getFirst();
        assertThat(charge.get("kind")).isEqualTo("THERAPY");
        assertThat((BigDecimal) charge.get("amount")).isEqualByComparingTo("1500.00");
        assertThat(charge.get("visit_id")).isEqualTo(visit);
        assertThat(charge.get("source_id")).isEqualTo(String.valueOf(id));
        assertThat(charge.get("extra")).isEqualTo(false);
    }

    @Test
    void aSessionOutsideThePackageOrBeyondItIsAnExtraCharge() throws Exception {
        long sold = soldPackage(1);
        long line = planLine(sold);
        long outside = started(null, 8);
        ok(end(outside, "PARTIAL", "PATIENT_UNWELL"));
        assertThat(uses(outside)).isZero();
        assertThat(charges(outside)).hasSize(1).first().extracting("extra").isEqualTo(true);

        // The one day of the package was used yesterday.
        long yesterday = session(line, -1, 8);
        jdbc.update("UPDATE treatment.package_entitlement SET valid_from = valid_from - 1 WHERE id = ?", sold);
        jdbc.update("UPDATE treatment.therapy_session SET status = 'IN_PROGRESS' WHERE id = ?", yesterday);
        ok(end(yesterday, "DONE", null));
        assertThat(uses(yesterday)).isEqualTo(1);
        long beyond = started(line, 10);
        ok(end(beyond, "DONE", null));
        assertThat(uses(beyond)).isZero();
        assertThat(charges(beyond)).hasSize(1).first().extracting("extra").isEqualTo(true);
    }

    @Test
    void anInpatientIsChargedOnTheAdmissionAndANonPayingPatientIsNot() throws Exception {
        visit(patient, "PAYING", 0);
        long admission = id("INSERT INTO ipd.admission (admission_no, patient_id, doctor_id, ward_type, admitted_at, "
            + "created_by) VALUES (?, ?, ?, 'PAYING', now() - interval '2 days', 'test')", unique(), patient, doctor());
        long id = started(null, 8);
        ok(end(id, "DONE", null));
        assertThat(charges(id)).hasSize(1).first().extracting("admission_id", "visit_id")
            .containsExactly(admission, null);

        overrides.set(SettingKeys.MONEY_NON_PAYING_CHARGES_THERAPY, "NO");
        pid = unique();
        patient = patient(pid);
        visit(patient, "NON_PAYING", 0);
        long free = started(null, 10);
        ok(end(free, "DONE", null));
        assertThat(status(free)).isEqualTo("DONE");
        assertThat(charges(free)).isEmpty();
    }

    @Test
    void everyPreCheckAndABloodPressureAreNeededToStart() throws Exception {
        long id = session(null, 0, 8);
        ObjectNode missing = startBody(120, 80);
        missing.withArray("preChecks").remove(0);
        refused(start(id, missing), "preChecks", "PreCheckMissing");
        ObjectNode unknown = startBody(120, 80);
        unknown.withArray("preChecks").add("NOPE");
        refused(start(id, unknown), "preChecks", "UnknownCode");
        ObjectNode noPressure = startBody(120, 80);
        noPressure.remove("systolic");
        refused(start(id, noPressure), "systolic", "NotNull");
        refused(start(id, startBody(301, 80)), "systolic", "Range");
        refused(start(id, startBody(80, 80)), "diastolic", "BpOrder");
        assertThat(status(id)).isEqualTo("SCHEDULED");
        ok(start(id, startBody(120, 80)));
        ok(start(id, startBody(120, 80)));
        assertThat(start(id, startBody(121, 80)).statusCode()).isEqualTo(409);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM treatment.session_pre_check WHERE session_id = ?",
            Integer.class, id)).isEqualTo(startBody(120, 80).get("preChecks").size());
    }

    @ParameterizedTest
    @CsvSource({"99,70", "141,70", "120,59", "120,91"})
    void aHeatTherapyIsBlockedOutsideTheWindow(int systolic, int diastolic) throws Exception {
        therapy = therapy(true);
        window("100", "140", "60", "90");
        long id = session(null, 0, 8);
        refused(start(id, startBody(systolic, diastolic)), "systolic", "BpOutsideWindow");
        assertThat(status(id)).isEqualTo("SCHEDULED");
    }

    @Test
    void theWindowIncludesItsLimitsAndMustBeSetForHeatOnly() throws Exception {
        long plain = session(null, 0, 8);
        ok(start(plain, startBody(299, 1)));
        therapy = therapy(true);
        long heat = session(null, 0, 10);
        refused(start(heat, startBody(120, 80)), "systolic", "BpWindowNotSet");
        window("100", "140", "60", null);
        refused(start(heat, startBody(120, 80)), "systolic", "BpWindowNotSet");
        window("100", "140", "60", "90");
        ok(start(heat, startBody(140, 60)));
    }

    @Test
    void aSessionThatDidNotStartCanOnlyBeSkipped() throws Exception {
        long id = session(null, 0, 8);
        assertThat(end(id, "DONE", null).statusCode()).isEqualTo(409);
        ok(end(id, "SKIPPED", "CONTRAINDICATION"));
        ok(end(id, "SKIPPED", "CONTRAINDICATION"));
        assertThat(end(id, "SKIPPED", "OTHER").statusCode()).isEqualTo(409);
        assertThat(start(id, startBody(120, 80)).statusCode()).isEqualTo(409);
    }

    @Test
    void onlyTodaysSessionsAreStarted() throws Exception {
        refused(start(session(null, 1, 8), startBody(120, 80)), "session", "NotToday");
        refused(end(session(null, -1, 8), "SKIPPED", "OTHER"), "session", "NotToday");
    }

    @Test
    void onlyATherapistOfTheSessionWithTheGrantRecordsIt() throws Exception {
        long mine = therapist;
        therapist = id("INSERT INTO treatment.therapist_profile (user_id, gender_code) VALUES (?, 'M')",
            id("INSERT INTO core.app_user (username, display_name) VALUES (?, 'Other therapist')",
                unique().toLowerCase()));
        long theirs = session(null, 0, 8);
        therapist = mine;
        assertThat(start(theirs, startBody(120, 80)).statusCode()).isEqualTo(404);
        assertThat(end(theirs, "SKIPPED", "OTHER").statusCode()).isEqualTo(404);
        assertThat(status(theirs)).isEqualTo("SCHEDULED");
        long id = session(null, 0, 10);
        for (String[] call : new String[][] {{"/start", startBody(120, 80).toString()},
            {"/end", endBody("SKIPPED", "OTHER").toString()}}) {
            assertThat(send("POST", PATH + id + call[0], null, call[1]).statusCode()).isEqualTo(401);
            assertThat(send("POST", PATH + id + call[0], "treatment.plan.manage:F", call[1]).statusCode())
                .isEqualTo(403);
        }
    }
}
