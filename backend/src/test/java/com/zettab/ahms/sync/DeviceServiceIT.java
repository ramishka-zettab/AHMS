package com.zettab.ahms.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.settings.SettingKeys;
import com.zettab.ahms.settings.SettingOverrides;
import com.zettab.ahms.settings.SettingsService;
import com.zettab.ahms.support.PostgresIntegrationTest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.server.ResponseStatusException;

class DeviceServiceIT extends PostgresIntegrationTest {

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    AuditService audit;

    @Autowired
    PlatformTransactionManager txManager;

    @Autowired
    DeviceService service;

    @Autowired
    SettingsService settings;

    /** A service whose "now" is moved forward, to see the time-based warnings without waiting. */
    private DeviceService serviceAt(Instant now) {
        return new DeviceService(jdbc, audit, txManager, Clock.fixed(now, ZoneOffset.UTC), settings);
    }

    private static String unique() {
        return "T" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
    }

    private DeviceView view(DeviceService s, long id) {
        return s.list().stream().filter(v -> v.id() == id).findFirst().orElseThrow();
    }

    @Test
    void registerStoresTheDeviceAndOnlyAHashOfTheCredential() {
        String name = unique();
        RegisteredDevice registered = service.register(name, "Reception", false, "admin-1");

        assertThat(registered.credential()).hasSizeGreaterThanOrEqualTo(40);
        assertThat(registered.device().shortName()).isEqualTo(name);
        assertThat(registered.device().status()).isEqualTo(DeviceStatus.ACTIVE);
        assertThat(registered.device().registeredBy()).isEqualTo("admin-1");
        assertThat(registered.device().lastUploadAt()).isNull();

        String stored = jdbc.queryForObject("SELECT credential_hash FROM sync.device WHERE id = ?", String.class,
            registered.device().id());
        assertThat(stored).matches("[0-9a-f]{64}").doesNotContain(registered.credential());
    }

    @Test
    void registerWritesAnAuditRowWithoutTheCredential() {
        String name = unique();
        RegisteredDevice registered = service.register(name, "Pharmacy", false, "admin-audit");

        // Audit rows are never deleted, so match on this device's unique name, not only on its id.
        String details = jdbc.queryForObject(
            "SELECT details::text FROM audit.audit_event WHERE action = 'DEVICE_REGISTERED' "
                + "AND entity_id = ? AND details->>'shortName' = ?",
            String.class, String.valueOf(registered.device().id()), name);
        assertThat(details).doesNotContain(registered.credential());
    }

    @Test
    void authenticateAcceptsTheIssuedCredentialOnly() {
        RegisteredDevice registered = service.register(unique(), "Reception", false, "admin-1");

        assertThat(service.authenticate(registered.credential())).map(Device::id)
            .contains(registered.device().id());
        assertThat(service.authenticate(registered.credential() + "x")).isEmpty();
        assertThat(service.authenticate("")).isEmpty();
        assertThat(service.authenticate(null)).isEmpty();
    }

    @Test
    void aRevokedDeviceCanNoLongerAuthenticate() {
        RegisteredDevice registered = service.register(unique(), "Reception", false, "admin-1");

        Instant before = Instant.now().minusSeconds(1);
        service.revoke(registered.device().id(), "admin-2");

        assertThat(service.authenticate(registered.credential())).isEmpty();
        DeviceView after = view(service, registered.device().id());
        assertThat(after.status()).isEqualTo(DeviceStatus.REVOKED);
        assertThat(after.revokedBy()).isEqualTo("admin-2");
        assertThat(after.revokedAt()).isNotNull();
        assertThat(after.warning()).isEqualTo(UploadWarning.NONE);
        assertThat(jdbc.queryForObject(
            "SELECT count(*) FROM audit.audit_event WHERE action = 'DEVICE_REVOKED' AND entity_id = ? AND user_id = ? "
                + "AND at >= ?",
            Integer.class, String.valueOf(registered.device().id()), "admin-2", java.sql.Timestamp.from(before)))
            .isEqualTo(1);
    }

    @Test
    void revokingTwiceOrAnUnknownDeviceIsRefused() {
        RegisteredDevice registered = service.register(unique(), "Reception", false, "admin-1");
        service.revoke(registered.device().id(), "admin-1");

        assertThatThrownBy(() -> service.revoke(registered.device().id(), "admin-1"))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode().value()).isEqualTo(409));
        assertThatThrownBy(() -> service.revoke(-1, "admin-1"))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode().value()).isEqualTo(404));
    }

    @Test
    void theShortNameIsUnique() {
        String name = unique();
        service.register(name, "Reception", false, "admin-1");

        assertThatThrownBy(() -> service.register(name, "Pharmacy", false, "admin-1"))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode().value()).isEqualTo(409));
    }

    @Test
    void aRevokedDevicesNameCannotBeReusedSoOldRecordsStayUnambiguous() {
        String name = unique();
        RegisteredDevice first = service.register(name, "Reception", false, "admin-1");
        service.revoke(first.device().id(), "admin-1");

        assertThatThrownBy(() -> service.register(name, "Reception", false, "admin-1"))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode().value()).isEqualTo(409));
    }

    @Test
    void onlyOneActiveWardMainPerDepartmentButARevokedOneIsReplaceable() {
        String ward = "Ward-" + unique();
        RegisteredDevice first = service.register(unique(), ward, true, "admin-1");

        assertThatThrownBy(() -> service.register(unique(), ward, true, "admin-1"))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode().value()).isEqualTo(409));
        // A second, ordinary computer in the same ward is fine.
        service.register(unique(), ward, false, "admin-1");

        service.revoke(first.device().id(), "admin-1");
        RegisteredDevice replacement = service.register(unique(), ward, true, "admin-1");
        assertThat(replacement.device().wardMain()).isTrue();
    }

    @Test
    void wardMainRuleIgnoresCaseAndExtraSpacesInTheDepartmentName() {
        String ward = "Ward " + unique();
        service.register(unique(), ward, true, "admin-1");

        assertThatThrownBy(() -> service.register(unique(), ward.toLowerCase(), true, "admin-1"))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode().value()).isEqualTo(409));
        assertThatThrownBy(() -> service.register(unique(), "  " + ward.replace(" ", "   ") + " ", true, "admin-1"))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode().value()).isEqualTo(409));
    }

    @Test
    void wardMainRuleIgnoresUnicodeSpaces() {
        String ward = "Ward " + unique();
        service.register(unique(), ward, true, "admin-1");

        assertThatThrownBy(() -> service.register(unique(), ward.replace(" ", "\u00A0"), true, "admin-1"))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode().value()).isEqualTo(409));
        assertThatThrownBy(() -> service.register(unique(), "\u00A0\u2003", false, "admin-1"))
            .hasMessage("Invalid input");
    }

    @Test
    void aCredentialIsAcceptedOnlyForItsOwnActiveDevice() {
        String name = unique();
        RegisteredDevice registered = service.register(name, "Reception", false, "admin-1");

        String credential = registered.credential();
        assertThat(service.accepts(name, credential)).isTrue();
        assertThat(service.accepts(unique(), credential)).isFalse();
        assertThat(service.accepts("", credential)).isFalse();
        assertThat(service.accepts(null, credential)).isFalse();
        assertThat(service.accepts(name, "wrong")).isFalse();
        assertThat(service.accepts(name, null)).isFalse();

        service.revoke(registered.device().id(), "admin-1");
        assertThat(service.accepts(name, credential)).isFalse();
    }

    @Test
    void recordUploadByShortNameResetsTheWarning() {
        Instant start = Instant.parse("2026-07-01T08:00:00Z");
        String name = unique();
        long id = serviceAt(start).register(name, "Reception", false, "admin-1").device().id();
        jdbc.update("UPDATE sync.device SET registered_at = ? WHERE id = ?", java.sql.Timestamp.from(start), id);
        assertThat(view(serviceAt(start.plus(Duration.ofHours(5))), id).warning()).isEqualTo(UploadWarning.WARNING);

        serviceAt(start.plus(Duration.ofHours(5))).recordUpload(name);

        assertThat(view(serviceAt(start.plus(Duration.ofHours(6))), id).warning()).isEqualTo(UploadWarning.NONE);
    }

    @Test
    void badInputIsRefused() {
        assertThatThrownBy(() -> service.register("rec 1", "Reception", false, "a"))
            .hasMessage("Invalid input");
        assertThatThrownBy(() -> service.register("", "Reception", false, "a")).hasMessage("Invalid input");
        assertThatThrownBy(() -> service.register("X".repeat(21), "Reception", false, "a"))
            .hasMessage("Invalid input");
        assertThatThrownBy(() -> service.register(unique(), " ", false, "a")).hasMessage("Invalid input");
        assertThatThrownBy(() -> service.register(unique(), null, false, "a")).hasMessage("Invalid input");
    }

    @Test
    void warningAppearsAfterFourHoursAndAlertAfterTwentyFourWithoutUpload() {
        Instant start = Instant.parse("2026-06-01T08:00:00Z");
        DeviceService early = serviceAt(start);
        RegisteredDevice registered = early.register(unique(), "Reception", false, "admin-1");
        long id = registered.device().id();
        jdbc.update("UPDATE sync.device SET registered_at = ? WHERE id = ?", java.sql.Timestamp.from(start), id);

        assertThat(view(serviceAt(start.plus(Duration.ofHours(3))), id).warning()).isEqualTo(UploadWarning.NONE);
        assertThat(view(serviceAt(start.plus(Duration.ofHours(4))), id).warning()).isEqualTo(UploadWarning.WARNING);
        assertThat(view(serviceAt(start.plus(Duration.ofHours(24))), id).warning()).isEqualTo(UploadWarning.ALERT);

        // An upload clears it, and the clock then runs from that upload.
        Instant uploadAt = start.plus(Duration.ofHours(30));
        serviceAt(uploadAt).recordUpload(id);
        assertThat(view(serviceAt(uploadAt.plus(Duration.ofHours(1))), id).warning()).isEqualTo(UploadWarning.NONE);
        assertThat(view(serviceAt(uploadAt.plus(Duration.ofHours(5))), id).warning()).isEqualTo(UploadWarning.WARNING);
        assertThat(view(serviceAt(uploadAt), id).lastUploadAt()).isEqualTo(uploadAt);
    }

    @Test
    void recordUploadIgnoresARevokedDevice() {
        RegisteredDevice registered = service.register(unique(), "Reception", false, "admin-1");
        service.revoke(registered.device().id(), "admin-1");

        service.recordUpload(registered.device().id());

        assertThat(view(service, registered.device().id()).lastUploadAt()).isNull();
    }

    /** A device last heard from this long ago, by the running application's own clock. */
    private long silentFor(Duration silence) {
        long id = service.register(unique(), "Reception", false, "admin-1").device().id();
        jdbc.update("UPDATE sync.device SET registered_at = ? WHERE id = ?",
            java.sql.Timestamp.from(Instant.now().minus(silence)), id);
        return id;
    }

    @Test
    void changingEitherSettingChangesTheWarningWithoutARestart() {
        long id = silentFor(Duration.ofMinutes(150));
        try (SettingOverrides overrides = new SettingOverrides(jdbc, settings)) {
            assertThat(view(service, id).warning()).isEqualTo(UploadWarning.NONE);

            overrides.set(SettingKeys.OFFLINE_UPLOAD_WARNING, "2");
            assertThat(view(service, id).warning()).isEqualTo(UploadWarning.WARNING);

            overrides.set(SettingKeys.OFFLINE_ADMIN_ALERT, "2");
            assertThat(view(service, id).warning()).isEqualTo(UploadWarning.ALERT);
        }
    }

    @Test
    void aWarningTimeNotBelowTheAlertTimeGivesOnlyTheAlert() {
        long before = silentFor(Duration.ofMinutes(90));
        long after = silentFor(Duration.ofMinutes(150));
        try (SettingOverrides overrides = new SettingOverrides(jdbc, settings)) {
            overrides.set(SettingKeys.OFFLINE_UPLOAD_WARNING, "5");
            overrides.set(SettingKeys.OFFLINE_ADMIN_ALERT, "2");

            assertThat(view(service, before).warning()).isEqualTo(UploadWarning.NONE);
            assertThat(view(service, after).warning()).isEqualTo(UploadWarning.ALERT);
        }
    }
}
