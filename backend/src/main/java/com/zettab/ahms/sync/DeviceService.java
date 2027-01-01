package com.zettab.ahms.sync;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.settings.SettingKeys;
import com.zettab.ahms.settings.SettingsService;
import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/**
 * The device registry (AHMS-155): registers computers, hands out their credential once, revokes them, and tells
 * the sync API who is calling. Registration and revocation are audited.
 *
 * <p>For the sync upload API (AHMS-157): call {@link #accepts} with the credential the client sent, and
 * {@link #recordUpload} after a successful upload so the silence warnings reset.
 */
@Service
public class DeviceService implements DeviceRegistry {

    static final String REGISTERED = "DEVICE_REGISTERED";
    static final String REVOKED = "DEVICE_REVOKED";
    static final String ENTITY = "sync.device";

    private static final Pattern SHORT_NAME = Pattern.compile("[A-Z][A-Z0-9]{0,19}");
    private static final Pattern WHITE_SPACE = Pattern.compile("[\\s\\p{Z}\\u200B\\uFEFF]+");
    private static final int MAX_DEPARTMENT = 50;
    private static final int CREDENTIAL_BYTES = 32;
    private static final SecureRandom RANDOM = new SecureRandom();

    private static final String COLUMNS = "id, short_name, department, is_ward_main, status, registered_by, "
        + "registered_at, revoked_by, revoked_at, last_upload_at";
    private static final RowMapper<Device> DEVICE = DeviceService::mapDevice;

    private final JdbcTemplate jdbc;
    private final AuditService audit;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final SettingsService settings;

    DeviceService(JdbcTemplate jdbc, AuditService audit, PlatformTransactionManager txManager, Clock clock,
                  SettingsService settings) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.tx = new TransactionTemplate(txManager);
        this.clock = clock;
        this.settings = settings;
    }

    /**
     * Registers a computer and returns it with its credential (shown only here).
     *
     * @throws InvalidInputException   bad short name or department (400)
     * @throws ResponseStatusException 409 when the short name is taken (revoked ones included) or the department
     *                                 already has an active ward main computer
     */
    public RegisteredDevice register(String shortName, String department, boolean wardMain, String actor) {
        validate(shortName, department);
        String dept = normalise(department);
        String credential = newCredential();
        Instant now = clock.instant();
        try {
            Device device = tx.execute(status -> {
                Device saved = jdbc.queryForObject(
                    "INSERT INTO sync.device (short_name, department, is_ward_main, credential_hash, registered_by, "
                        + "registered_at) VALUES (?, ?, ?, ?, ?, ?) RETURNING " + COLUMNS,
                    DEVICE, shortName, dept, wardMain, hash(credential), actor, Timestamp.from(now));
                audit.record(new AuditEvent(actor, null, null, REGISTERED, ENTITY, String.valueOf(saved.id()), null, null,
                    Map.of("shortName", shortName, "wardMain", String.valueOf(wardMain))));
                return saved;
            });
            return new RegisteredDevice(device, credential);
        } catch (DuplicateKeyException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
    }

    /** Every device, revoked ones included, by short name, each with its silence warning as of now. */
    public List<DeviceView> list() {
        Instant now = clock.instant();
        Duration warnAfter = hours(SettingKeys.OFFLINE_UPLOAD_WARNING);
        Duration alertAfter = hours(SettingKeys.OFFLINE_ADMIN_ALERT);
        return jdbc.query("SELECT " + COLUMNS + " FROM sync.device ORDER BY short_name", DEVICE).stream()
            .map(d -> DeviceView.of(d, warningFor(d, now, warnAfter, alertAfter)))
            .toList();
    }

    /** Revokes a device: its credential stops working at once. 404 when unknown, 409 when already revoked. */
    public void revoke(long id, String actor) {
        Instant now = clock.instant();
        tx.executeWithoutResult(status -> {
            int changed = jdbc.update("UPDATE sync.device SET status = 'REVOKED', revoked_by = ?, revoked_at = ? "
                + "WHERE id = ? AND status = 'ACTIVE'", actor, Timestamp.from(now), id);
            if (changed == 0) {
                boolean exists = Boolean.TRUE.equals(
                    jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM sync.device WHERE id = ?)", Boolean.class, id));
                throw new ResponseStatusException(exists ? HttpStatus.CONFLICT : HttpStatus.NOT_FOUND);
            }
            audit.record(new AuditEvent(actor, null, null, REVOKED, ENTITY, String.valueOf(id), null, null, null));
        });
    }

    /** The active device that owns this credential, or empty (unknown, blank or revoked). */
    public Optional<Device> authenticate(String credential) {
        if (credential == null || credential.isBlank()) {
            return Optional.empty();
        }
        return jdbc.query("SELECT " + COLUMNS + " FROM sync.device WHERE credential_hash = ? AND status = 'ACTIVE'",
            DEVICE, hash(credential)).stream().findFirst();
    }

    @Override
    public boolean accepts(String deviceId, String credential) {
        return authenticate(credential).filter(d -> d.shortName().equals(deviceId)).isPresent();
    }

    /** True when this active computer is the main computer of that department; for a ward, its code (AHMS-79, Q30). */
    public boolean isWardMain(String shortName, String department) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM sync.device WHERE short_name = ? "
            + "AND is_ward_main AND status = 'ACTIVE' AND lower(btrim(department)) = lower(btrim(?)))", Boolean.class,
            shortName, department));
    }

    /** Same as {@link #recordUpload(long)}, for the device's short name. */
    @Override
    public void recordUpload(String deviceId) {
        jdbc.update("UPDATE sync.device SET last_upload_at = ? WHERE short_name = ? AND status = 'ACTIVE'",
            Timestamp.from(clock.instant()), deviceId);
    }

    /** Marks a successful upload from an active device, which resets its silence warnings. */
    public void recordUpload(long deviceId) {
        jdbc.update("UPDATE sync.device SET last_upload_at = ? WHERE id = ? AND status = 'ACTIVE'",
            Timestamp.from(clock.instant()), deviceId);
    }

    /** Seeded, and the settings screen cannot blank it, so a missing value is a broken database. */
    private Duration hours(String key) {
        return Duration.ofHours(
            settings.integer(key).orElseThrow(() -> new IllegalStateException("Setting is not set: " + key)));
    }

    private static UploadWarning warningFor(Device d, Instant now, Duration warnAfter, Duration alertAfter) {
        if (d.status() == DeviceStatus.REVOKED) {
            return UploadWarning.NONE;
        }
        Instant lastActivity = d.lastUploadAt() != null ? d.lastUploadAt() : d.registeredAt();
        return UploadWarning.of(lastActivity, now, warnAfter, alertAfter);
    }

    private static void validate(String shortName, String department) {
        List<FieldIssue> issues = new java.util.ArrayList<>();
        if (shortName == null || !SHORT_NAME.matcher(shortName).matches()) {
            issues.add(FieldIssue.of("shortName", "Pattern"));
        }
        if (department == null || normalise(department).isEmpty()) {
            issues.add(FieldIssue.of("department", "NotBlank"));
        } else if (normalise(department).length() > MAX_DEPARTMENT) {
            issues.add(FieldIssue.of("department", "Size"));
        }
        if (!issues.isEmpty()) {
            throw new InvalidInputException(issues);
        }
    }

    /**
     * Trims and collapses any run of white space (ASCII or Unicode, such as a non-breaking space from pasted text)
     * to one space, so "Ward 3" and "Ward\u00A0\u00A03" are the same department for the ward-main rule.
     */
    static String normalise(String text) {
        return WHITE_SPACE.matcher(text).replaceAll(" ").strip();
    }

    private static String newCredential() {
        byte[] bytes = new byte[CREDENTIAL_BYTES];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String hash(String credential) {
        try {
            return HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(credential.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is always available", e);
        }
    }

    private static Device mapDevice(ResultSet rs, int row) throws SQLException {
        return new Device(rs.getLong("id"), rs.getString("short_name"), rs.getString("department"),
            rs.getBoolean("is_ward_main"), DeviceStatus.valueOf(rs.getString("status")),
            rs.getString("registered_by"), instant(rs, "registered_at"), rs.getString("revoked_by"),
            instant(rs, "revoked_at"), instant(rs, "last_upload_at"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp ts = rs.getTimestamp(column);
        return ts == null ? null : ts.toInstant();
    }
}
