package com.zettab.ahms.sync;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.ipd.AdmittedPatientsSyncJob;
import com.zettab.ahms.opd.TodaysAppointmentsSyncJob;
import com.zettab.ahms.settings.SettingsService;
import com.zettab.ahms.support.PostgresIntegrationTest;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** AHMS-19: what a computer pulls down, who may pull what, and how far back it keeps. */
class SyncPullIT extends PostgresIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int MAX_PAGES = 2000;
    private static final String FULL = "patient.view:F,patient.create:F,settings.edit:F";

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    DeviceService devices;

    @Autowired
    DataSource dataSource;

    @Autowired
    SettingsService settingsService;

    @Autowired
    TodaysAppointmentsSyncJob todaysAppointments;

    @Autowired
    AdmittedPatientsSyncJob admittedPatients;

    private String user;
    private String deviceA;
    private String deviceB;
    private final Map<String, String> credentials = new HashMap<>();

    @BeforeEach
    void setUp() {
        user = String.valueOf(jdbc.queryForObject(
            "INSERT INTO core.app_user (username, display_name) VALUES (?, 'Pull test') RETURNING id",
            Long.class, "pull-" + UUID.randomUUID()));
        deviceA = register();
        deviceB = register();
    }

    @AfterEach
    void restoreWindow() throws Exception {
        setHistoryMonths("12");
    }

    private String register() {
        String name = "P" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
        credentials.put(name, devices.register(name, "Reception", false, "sync-pull-it").credential());
        return name;
    }

    private HttpResponse<String> send(String method, String path, String grants, String body) throws Exception {
        return send(method, path, grants, body, null);
    }

    private HttpResponse<String> send(String method, String path, String grants, String body, String credential)
            throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1" + path))
            .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body))
            .header("Content-Type", "application/json");
        if (credential != null) {
            b.header("X-Device-Credential", credential);
        }
        if (grants != null) {
            b.header("X-Test-User", user).header("X-Test-Grants", grants);
        }
        return HttpClient.newHttpClient().send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> pullRaw(String device, String cursor, String grants) throws Exception {
        String since = cursor == null ? "" : "&since=" + URLEncoder.encode(cursor, StandardCharsets.UTF_8);
        return send("GET", "/sync/changes?deviceId=" + device + since, grants, null, credentials.get(device));
    }

    private JsonNode pull(String device, String cursor, String grants) throws Exception {
        HttpResponse<String> response = pullRaw(device, cursor, grants);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    /** A computer's copy: applies pages until there is no more, the way the client will. */
    private final class Replica {
        final String device;
        final String grants;
        final Map<Long, JsonNode> patients = new HashMap<>();
        final List<Boolean> resets = new ArrayList<>();
        String cursor;
        JsonNode lastSnapshots;

        Replica(String device, String grants) {
            this.device = device;
            this.grants = grants;
        }

        /** @return the patient ids received by this run */
        List<Long> sync() throws Exception {
            List<Long> received = new ArrayList<>();
            lastSnapshots = null;
            JsonNode page;
            int pages = 0;
            do {
                assertThat(++pages).as("a pull that never ends").isLessThan(MAX_PAGES);
                page = pull(device, cursor, grants);
                if (page.get("reset").asBoolean()) {
                    patients.clear();
                    resets.add(true);
                }
                for (JsonNode change : page.get("changes")) {
                    assertThat(change.get("entity").asString()).isEqualTo("patient");
                    patients.put(change.get("id").asLong(), change.get("data"));
                    received.add(change.get("id").asLong());
                }
                if (lastSnapshots == null && page.hasNonNull("snapshots")) {
                    lastSnapshots = page.get("snapshots");
                }
                cursor = page.get("cursor").asString();
            } while (page.get("hasMore").asBoolean());
            return received;
        }
    }

    private long newPatient(String firstName) {
        long id = jdbc.queryForObject("INSERT INTO patient.patient (pid, first_name, sex_code, date_of_birth, "
            + "preferred_language, patient_type_default) VALUES (?, ?, 'F', DATE '1980-02-03', 'EN', 'PAYING') "
            + "RETURNING id", Long.class, "P-" + UUID.randomUUID().toString().substring(0, 12), firstName);
        jdbc.update("INSERT INTO patient.patient_contact (patient_id, mobile, address) VALUES (?, '0700000000', 'Road')",
            id);
        return id;
    }

    private void editAddress(long id, int version, String address) throws Exception {
        HttpResponse<String> response = send("PUT", "/patients/" + id, FULL, "{\"version\":" + version
            + ",\"mobile\":\"0700000000\",\"address\":\"" + address + "\",\"patientType\":\"PAYING\","
            + "\"emergencyContact\":{\"name\":\"Bo\",\"relationshipCode\":\"SPOUSE\",\"phone\":\"0700000001\"}}");
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    }

    private void setHistoryMonths(String months) throws Exception {
        long version = jdbc.queryForObject(
            "SELECT lock_version FROM core.setting WHERE setting_key = 'offline.history_months'", Long.class);
        HttpResponse<String> response = send("PUT", "/admin/settings", FULL, "{\"changes\":[{\"key\":"
            + "\"offline.history_months\",\"value\":\"" + months + "\",\"lockVersion\":" + version + "}]}");
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    }

    /** Makes a patient's last change look this many months old. */
    private void age(long patientId, int months) {
        jdbc.update("UPDATE sync.change_mark SET changed_at = now() - make_interval(months => ?) "
            + "WHERE entity = 'patient' AND entity_id = ?", months, patientId);
    }

    @Test
    void aSecondPullSendsOnlyWhatChangedSince() throws Exception {
        long first = newPatient("Pullone");
        Replica a = new Replica(deviceA, FULL);
        assertThat(a.sync()).contains(first);

        assertThat(a.sync()).isEmpty();

        long second = newPatient("Pulltwo");
        assertThat(a.sync()).containsExactly(second);
        jdbc.update("INSERT INTO patient.allergy (patient_id, substance, recorded_by) VALUES (?, 'Nuts', ?)",
            first, Long.parseLong(user));
        assertThat(a.sync()).containsExactly(first);
        assertThat(a.patients.get(first).get("allergies").get(0).get("substance").asString()).isEqualTo("Nuts");
    }

    @Test
    void twoComputersEndUpWithTheSameRecords() throws Exception {
        long one = newPatient("Convergeone");
        long two = newPatient("Convergetwo");
        Replica a = new Replica(deviceA, FULL);
        Replica b = new Replica(deviceB, FULL);
        a.sync();
        b.sync();

        editAddress(one, 0, "First Road");
        editAddress(two, 0, "Second Road");
        a.sync();
        editAddress(one, 1, "Third Road");
        b.sync();
        a.sync();

        assertThat(a.patients.get(one).get("address").asString()).isEqualTo("Third Road");
        assertThat(a.patients).isEqualTo(b.patients);
    }

    @Test
    void aChangeThatCommitsLateIsNotSkipped() throws Exception {
        Replica a = new Replica(deviceA, FULL);
        a.sync();
        try (Connection slow = dataSource.getConnection()) {
            slow.setAutoCommit(false);
            long late;
            try (Statement s = slow.createStatement();
                    ResultSet rs = s.executeQuery("INSERT INTO patient.patient (pid, first_name, sex_code, "
                        + "date_of_birth, preferred_language, patient_type_default) VALUES ('L-"
                        + UUID.randomUUID().toString().substring(0, 12)
                        + "', 'Late', 'F', DATE '1980-02-03', 'EN', 'PAYING') RETURNING id")) {
                rs.next();
                late = rs.getLong(1);
            }
            long quick = newPatient("Quick");
            assertThat(a.sync()).containsExactly(quick);

            slow.commit();

            assertThat(a.sync()).containsExactly(late);
        }
    }

    @Test
    void manyChangesArriveInPagesWithoutLossOrRepeat() throws Exception {
        Replica a = new Replica(deviceA, FULL);
        a.sync();
        List<Long> created = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            created.add(newPatient("Paged" + i));
        }

        JsonNode page = pull(deviceA, a.cursor, FULL);

        // The test profile pages by 2.
        assertThat(page.get("changes").size()).isEqualTo(2);
        assertThat(page.get("hasMore").asBoolean()).isTrue();
        assertThat(a.sync()).containsExactlyElementsOf(created);
    }

    @Test
    void patientRowsAreNeverSentWithoutAFullViewGrant() throws Exception {
        newPatient("Hidden");

        for (String grants : new String[] {"patient.view:L", "patient.create:F", "sync.status.view:F"}) {
            Replica r = new Replica(deviceA, grants);
            assertThat(r.sync()).as(grants).isEmpty();
            assertThat(r.lastSnapshots.has("referenceData")).as(grants).isTrue();
        }
    }

    @Test
    void losingOrGainingAccessRestartsTheCopy() throws Exception {
        long id = newPatient("Access");
        Replica full = new Replica(deviceA, FULL);
        full.sync();

        JsonNode narrowed = pull(deviceA, full.cursor, "patient.view:L");
        assertThat(narrowed.get("reset").asBoolean()).isTrue();
        assertThat(narrowed.get("changes").size()).isZero();

        JsonNode widened = pull(deviceA, narrowed.get("cursor").asString(), FULL);
        assertThat(widened.get("reset").asBoolean()).isTrue();
        Replica again = new Replica(deviceA, FULL);
        assertThat(again.sync()).contains(id);
    }

    @Test
    void theMonthsKeptComeFromSettings() throws Exception {
        long recent = newPatient("Recent");
        long old = newPatient("Old");
        age(old, 20);
        Replica a = new Replica(deviceA, FULL);
        assertThat(a.sync()).contains(recent).doesNotContain(old);

        setHistoryMonths("24");

        assertThat(a.sync()).contains(recent, old);
        assertThat(a.resets).containsExactly(true);
    }

    @Test
    void aBookingOrAVisitBringsAnOldPatientBackIntoTheWindow() throws Exception {
        long booked = newPatient("Booked");
        long seen = newPatient("Seen");
        long neither = newPatient("Neither");
        for (long id : new long[] {booked, seen, neither}) {
            age(id, 20);
        }
        Replica a = new Replica(deviceA, FULL);
        assertThat(a.sync()).doesNotContain(booked, seen, neither);
        long doctor = newDoctor();

        jdbc.update("INSERT INTO opd.appointment (patient_id, doctor_id, starts_at, created_by) "
            + "VALUES (?, ?, now(), 'sync-pull-it')", booked, doctor);
        jdbc.update("INSERT INTO opd.visit (visit_no, patient_id, doctor_id, visit_date, visit_type, source, "
            + "created_by) VALUES (?, ?, ?, current_date, 'PAYING', 'WALK_IN', 'sync-pull-it')",
            "V-" + UUID.randomUUID(), seen, doctor);

        assertThat(a.sync()).containsExactly(booked, seen);

        age(booked, 20);
        age(seen, 20);
        jdbc.update("UPDATE opd.appointment SET status = 'ARRIVED' WHERE patient_id = ?", booked);
        jdbc.update("UPDATE opd.visit SET status = 'IN_CONSULTATION' WHERE patient_id = ?", seen);

        assertThat(a.sync()).containsExactly(booked, seen);
    }

    @Test
    void anAdmittedPatientStaysInTheWindowForTheWholeStay() throws Exception {
        long staying = newPatient("Staying");
        long leaving = newPatient("Leaving");
        age(staying, 20);
        age(leaving, 20);
        Replica a = new Replica(deviceA, FULL);
        assertThat(a.sync()).doesNotContain(staying, leaving);
        long doctor = newDoctor();

        admit(staying, doctor);
        admit(leaving, doctor);
        assertThat(a.sync()).containsExactly(staying, leaving);

        jdbc.update("UPDATE ipd.admission SET status = 'DISCHARGED', discharged_at = now() WHERE patient_id = ?",
            leaving);
        assertThat(a.sync()).containsExactly(leaving);

        // Long after both were last changed: only the one still in the hospital comes back.
        age(staying, 20);
        age(leaving, 20);
        Replica fresh = new Replica(deviceB, FULL);
        assertThat(fresh.sync()).doesNotContain(staying, leaving);
        admittedPatients.run();
        assertThat(fresh.sync()).containsExactly(staying);
        admittedPatients.run();
        assertThat(fresh.sync()).as("marked once a day").isEmpty();
    }

    private void admit(long patient, long doctor) {
        jdbc.update("INSERT INTO ipd.admission (admission_no, patient_id, doctor_id, ward_type, admitted_at, "
            + "created_by) VALUES (?, ?, ?, 'PAYING', now(), 'sync-pull-it')", "A-" + UUID.randomUUID(), patient, doctor);
    }

    private long newDoctor() {
        long account = jdbc.queryForObject(
            "INSERT INTO core.app_user (username, display_name) VALUES (?, 'Pull doctor') RETURNING id",
            Long.class, "doctor-" + UUID.randomUUID());
        return jdbc.queryForObject("INSERT INTO opd.doctor_profile (user_id, registration_number) VALUES (?, 'R1') "
            + "RETURNING id", Long.class, account);
    }

    @Test
    void anAppointmentTodayKeepsAPatientWhoBookedBeforeTheWindow() throws Exception {
        long today = newPatient("Today");
        long cancelled = newPatient("Cancelled");
        long later = newPatient("Later");
        long doctor = newDoctor();
        book(today, doctor, 0, "BOOKED", null);
        book(cancelled, doctor, 0, "CANCELLED", "OTHER");
        book(later, doctor, 3, "BOOKED", null);
        for (long id : new long[] {today, cancelled, later}) {
            age(id, 20);
        }
        Replica a = new Replica(deviceA, FULL);
        assertThat(a.sync()).doesNotContain(today, cancelled, later);

        todaysAppointments.run();

        assertThat(a.sync()).containsExactly(today);
        todaysAppointments.run();
        assertThat(a.sync()).as("marked once a day").isEmpty();
    }

    private void book(long patient, long doctor, int daysAhead, String status, String cancelReason) {
        jdbc.update("INSERT INTO opd.appointment (patient_id, doctor_id, starts_at, status, cancel_reason_code, "
            + "created_by) VALUES (?, ?, now() + make_interval(days => ?), ?, ?, 'sync-pull-it')", patient, doctor,
            daysAhead, status, cancelReason);
    }

    @Test
    void eachChangeSaysWhenTheRecordChanged() throws Exception {
        long id = newPatient("Dated");
        age(id, 2);
        String cursor = null;
        JsonNode page;
        Instant changedAt = null;
        do {
            page = pull(deviceA, cursor, FULL);
            for (JsonNode change : page.get("changes")) {
                if (change.get("id").asLong() == id) {
                    changedAt = Instant.parse(change.get("changedAt").asString());
                }
            }
            cursor = page.get("cursor").asString();
        } while (page.get("hasMore").asBoolean());

        assertThat(changedAt).isBetween(Instant.now().minus(Duration.ofDays(70)),
            Instant.now().minus(Duration.ofDays(50)));
    }

    @Test
    void referenceDataAndSettingsComeFirstAndAgainOnlyWhenTheyChange() throws Exception {
        Replica a = new Replica(deviceA, FULL);
        a.sync();
        assertThat(a.lastSnapshots.get("referenceData").toString()).contains("allergy_severity");
        assertThat(a.lastSnapshots.get("settings").toString()).contains("offline.history_months");

        a.sync();
        assertThat(a.lastSnapshots).isNull();

        setHistoryMonths("13");
        a.sync();
        assertThat(a.lastSnapshots.get("settings").toString()).contains("\"13\"");
    }

    @Test
    void onlyRegisteredDevicesAndSignedInUsersMayPull() throws Exception {
        assertThat(pullRaw(deviceA, null, null).statusCode()).isEqualTo(401);
        assertThat(pullRaw("NOSUCH1", null, FULL).statusCode()).isEqualTo(403);
        assertThat(pullRaw("%00", null, FULL).statusCode()).isEqualTo(403);
        jdbc.update("UPDATE sync.device SET status = 'REVOKED', revoked_at = now(), revoked_by = 'x' "
            + "WHERE short_name = ?", deviceB);
        assertThat(pullRaw(deviceB, null, FULL).statusCode()).isEqualTo(403);
    }

    @Test
    void aComputerMustProveItIsTheOneItNames() throws Exception {
        String path = "/sync/changes?deviceId=" + deviceA;
        assertThat(send("GET", path, FULL, null, null).statusCode()).isEqualTo(403);
        assertThat(send("GET", path, FULL, null, "wrong").statusCode()).isEqualTo(403);
        assertThat(send("GET", path, FULL, null, credentials.get(deviceB)).statusCode()).isEqualTo(403);
    }

    @Test
    void aRestoredDatabaseRestartsTheCopyEvenAfterNewWrites() throws Exception {
        newPatient("Before");
        Replica a = new Replica(deviceA, FULL);
        a.sync();
        long backup = jdbc.queryForObject("SELECT last_version FROM sync.change_counter", Long.class);
        newPatient("Lost");
        a.sync();
        // What a restore does: the history after the backup is gone and its version numbers are handed out again.
        jdbc.update("DELETE FROM sync.change_mark WHERE version > ?", backup);
        jdbc.update("DELETE FROM sync.change_version WHERE version > ?", backup);
        jdbc.update("UPDATE sync.change_counter SET last_version = ?", backup);
        List<Long> after = List.of(newPatient("Afterone"), newPatient("Aftertwo"), newPatient("Afterthree"));

        assertThat(a.sync()).containsAll(after);
        assertThat(a.resets).containsExactly(true);
    }

    @Test
    void aCursorAheadOfTheServerRestartsTheCopy() throws Exception {
        newPatient("Ahead");
        Replica a = new Replica(deviceA, FULL);
        a.sync();
        long last = jdbc.queryForObject("SELECT last_version FROM sync.change_counter", Long.class);
        jdbc.update("DELETE FROM sync.change_version WHERE version = ?", last);

        assertThat(pull(deviceA, a.cursor, FULL).get("reset").asBoolean()).isTrue();
    }

    @Test
    void nothingIsSentWhileTheMonthsAreUnset() throws Exception {
        newPatient("Unset");
        jdbc.update("UPDATE core.setting SET value = NULL WHERE setting_key = 'offline.history_months'");
        ReflectionTestUtils.invokeMethod(settingsService, "dropCacheAfterCommit");
        try {
            Replica a = new Replica(deviceA, FULL);
            assertThat(a.sync()).isEmpty();
        } finally {
            jdbc.update("UPDATE core.setting SET value = '12' WHERE setting_key = 'offline.history_months'");
            ReflectionTestUtils.invokeMethod(settingsService, "dropCacheAfterCommit");
        }
    }

    @Test
    void onlyWhatOfflineScreensNeedIsSentFromSettings() throws Exception {
        jdbc.update("UPDATE core.setting SET pending_value = '03:33', pending_at = now() "
            + "WHERE setting_key = 'ward.meal_times'");
        try {
            Replica a = new Replica(deviceA, "sync.status.view:F");
            a.sync();
            String sent = a.lastSnapshots.get("settings").toString();

            assertThat(sent).contains("security.idle_timeout", "limits.discount_auto_approve")
                .doesNotContain("03:33", "security.lockout_attempts", "security.password_min_length", "security.mfa");
        } finally {
            jdbc.update("UPDATE core.setting SET pending_value = NULL, pending_at = NULL "
                + "WHERE setting_key = 'ward.meal_times'");
        }
    }

    @Test
    void theOfflineRecordCarriesNoAge() throws Exception {
        long id = newPatient("Ageless");
        Replica a = new Replica(deviceA, FULL);
        a.sync();

        assertThat(a.patients.get(id).has("dateOfBirth")).isTrue();
        assertThat(a.patients.get(id).has("age")).isFalse();
    }

    @Test
    void aCursorTheServerDidNotWriteIsRefused() throws Exception {
        for (String cursor : new String[] {"nonsense!", "MXwyfDN8", "' OR 1=1 --"}) {
            assertThat(pullRaw(deviceA, cursor, FULL).statusCode()).as(cursor).isEqualTo(400);
        }
    }

    @Test
    void aPullThatSendsPatientsIsAudited() throws Exception {
        newPatient("Audited");
        new Replica(deviceA, FULL).sync();

        List<String> rows = jdbc.queryForList("SELECT details::text FROM audit.audit_event "
            + "WHERE action = 'SYNC_PULLED' AND entity_id = ?", String.class, deviceA);

        assertThat(rows).isNotEmpty();
        assertThat(rows.get(0)).contains("records").doesNotContain("Audited");
    }
}
