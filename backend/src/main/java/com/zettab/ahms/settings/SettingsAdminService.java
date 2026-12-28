package com.zettab.ahms.settings;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Changes settings: saves, proposals, approvals, history. Each change writes a history row (with the values) and an
 * audit row (with the key and hashes only) in the same transaction. Rows are locked before anything is audited, in
 * key order, because the audit log holds its own lock until the transaction ends.
 */
@Service
public class SettingsAdminService {

    private static final String ENTITY = "setting";
    private static final int HISTORY_LIMIT = 100;
    private static final String COLUMNS = "SELECT id, setting_key, group_code, value_type, value, unit, min_value, "
        + "max_value, choices, label_en, label_si, label_ta, requires_clinical_approval, pending_value, pending_by, "
        + "pending_at, updated_at, lock_version FROM core.setting ";
    private static final String SCREEN_ORDER = "ORDER BY array_position(ARRAY['HOSPITAL', 'MONEY', 'SECURITY', "
        + "'WARD', 'LIMITS', 'OFFLINE']::varchar[], group_code), sort_order, setting_key";

    private final JdbcTemplate jdbc;
    private final SettingsService settings;
    private final AuditService audit;
    private final Clock clock;

    SettingsAdminService(JdbcTemplate jdbc, SettingsService settings, AuditService audit, Clock clock) {
        this.jdbc = jdbc;
        this.settings = settings;
        this.audit = audit;
        this.clock = clock;
    }

    public List<SettingView> list() {
        return jdbc.query(COLUMNS + SCREEN_ORDER, (rs, i) -> map(rs)).stream().map(row -> row.view(null)).toList();
    }

    /** The settings a clinician signs off. */
    public List<SettingView> clinical(String userId) {
        long me = Long.parseLong(userId);
        return jdbc.query(COLUMNS + "WHERE requires_clinical_approval " + SCREEN_ORDER, (rs, i) -> map(rs)).stream()
            .map(row -> row.view(row.proposedBy(me))).toList();
    }

    public List<SettingHistoryEntry> history(String key) {
        Long id = jdbc.query("SELECT id FROM core.setting WHERE setting_key = ?",
            rs -> rs.next() ? rs.getLong(1) : null, key);
        if (id == null) {
            throw new SettingNotFoundException();
        }
        return jdbc.query("SELECT action, old_value, new_value, changed_by, changed_at FROM core.setting_history "
            + "WHERE setting_id = ? ORDER BY id DESC LIMIT ?",
            (rs, i) -> new SettingHistoryEntry(rs.getString("action"), rs.getString("old_value"),
                rs.getString("new_value"), rs.getLong("changed_by"), instant(rs, "changed_at")), id, HISTORY_LIMIT);
    }

    /** All or nothing: every entry is checked before the first one is written. */
    @Transactional
    public List<SettingView> change(List<SettingChange> changes, String userId, String ip) {
        List<FieldIssue> issues = new ArrayList<>();
        Map<String, SettingChange> byKey = new TreeMap<>();   // key order: two savers cannot deadlock
        for (SettingChange change : changes) {
            if (byKey.put(change.key(), change) != null) {
                issues.add(FieldIssue.of(change.key(), null));
            }
        }
        Map<String, Row> rows = lockInKeyOrder(byKey.keySet());
        List<Pending> writes = new ArrayList<>();
        boolean stale = false;
        for (SettingChange change : byKey.values()) {
            Row row = rows.get(change.key());
            if (row == null) {
                issues.add(FieldIssue.of(change.key(), "UnknownCode"));
                continue;
            }
            try {
                writes.add(new Pending(row, SettingValue.normalise(row.definition(), change.value())));
            } catch (InvalidInputException e) {
                issues.addAll(e.issues());
            }
            stale |= row.lockVersion() != change.lockVersion();
        }
        if (!issues.isEmpty()) {
            throw new InvalidInputException(issues);
        }
        if (stale) {
            throw new SettingConflictException();
        }
        requireReachableThreshold(rows, writes);
        long me = Long.parseLong(userId);
        for (Pending write : writes) {
            Row row = write.row();
            String value = write.value();
            if (row.clinical()) {
                propose(row, value, me, userId, ip);
            } else if (!value.equals(row.value())) {
                jdbc.update("UPDATE core.setting SET value = ?, updated_by = ?, updated_at = ?, "
                    + "lock_version = lock_version + 1 WHERE id = ?", value, me, now(), row.id());
                record(row, "CHANGED", row.value(), value, me, userId, ip);
                settings.dropCacheAfterCommit();
            }
        }
        return list();
    }

    /**
     * Locks the rows of the save, and every row a rule across settings reads, so two savers cannot break it between
     * them. Key order, so they cannot deadlock. An unknown key maps to null.
     */
    private Map<String, Row> lockInKeyOrder(Set<String> saved) {
        Set<String> keys = new TreeSet<>(saved);
        if (saved.stream().anyMatch(DuplicateThresholdRule.KEYS::contains)) {
            keys.addAll(DuplicateThresholdRule.KEYS);
        }
        Map<String, Row> rows = new HashMap<>();
        keys.forEach(key -> rows.put(key, lock(key)));
        return rows;
    }

    /** Checked on the values as they will be after the whole batch. */
    private void requireReachableThreshold(Map<String, Row> rows, List<Pending> writes) {
        Map<String, String> changed = writes.stream()
            .filter(w -> DuplicateThresholdRule.KEYS.contains(w.row().key()) && !w.value().equals(w.row().value()))
            .collect(Collectors.toMap(w -> w.row().key(), Pending::value));
        if (changed.isEmpty()) {
            return;
        }
        Map<String, String> after = new HashMap<>();
        DuplicateThresholdRule.KEYS.forEach(key -> after.put(key, changed.getOrDefault(key, rows.get(key).value())));
        List<FieldIssue> issues = DuplicateThresholdRule.check(after, changed.keySet());
        if (!issues.isEmpty()) {
            throw new InvalidInputException(issues);
        }
    }

    /** Puts the waiting value in force. Nobody approves their own proposal. */
    @Transactional
    public SettingView approve(String key, long lockVersion, String userId, String ip) {
        Row row = waiting(key, lockVersion);
        long me = Long.parseLong(userId);
        if (row.proposedBy(me)) {
            throw new AccessDeniedException("A second person must approve");
        }
        jdbc.update("UPDATE core.setting SET value = pending_value, pending_value = NULL, pending_by = NULL, "
            + "pending_at = NULL, updated_by = ?, updated_at = ?, lock_version = lock_version + 1 WHERE id = ?",
            me, now(), row.id());
        record(row, "APPROVED", row.value(), row.pendingValue(), me, userId, ip);
        settings.dropCacheAfterCommit();
        return lock(key).view(false);
    }

    /** Drops the waiting value; the value in force stays. A proposer may withdraw their own. */
    @Transactional
    public SettingView reject(String key, long lockVersion, String userId, String ip) {
        Row row = waiting(key, lockVersion);
        jdbc.update("UPDATE core.setting SET pending_value = NULL, pending_by = NULL, pending_at = NULL, "
            + "lock_version = lock_version + 1 WHERE id = ?", row.id());
        record(row, "REJECTED", row.value(), row.pendingValue(), Long.parseLong(userId), userId, ip);
        return lock(key).view(false);
    }

    private void propose(Row row, String value, long me, String userId, String ip) {
        // Compared with what is already asked for, so sending the form again does not change the proposer.
        String asked = row.pendingValue() != null ? row.pendingValue() : row.value();
        if (Objects.equals(value, asked)) {
            return;
        }
        jdbc.update("UPDATE core.setting SET pending_value = ?, pending_by = ?, pending_at = ?, "
            + "lock_version = lock_version + 1 WHERE id = ?", value, me, now(), row.id());
        record(row, "PROPOSED", row.value(), value, me, userId, ip);
    }

    private Row waiting(String key, long lockVersion) {
        Row row = lock(key);
        if (row == null || !row.clinical()) {
            throw new SettingNotFoundException();
        }
        if (row.lockVersion() != lockVersion || row.pendingValue() == null) {
            throw new SettingConflictException();
        }
        return row;
    }

    private void record(Row row, String action, String oldValue, String newValue, long me, String userId, String ip) {
        jdbc.update("INSERT INTO core.setting_history (setting_id, action, old_value, new_value, changed_by, "
            + "changed_at) VALUES (?, ?, ?, ?, ?, ?)", row.id(), action, oldValue, newValue, me, now());
        audit.record(new AuditEvent(userId, null, ip, "SETTING_" + action, ENTITY, row.key(), hash(oldValue),
            hash(newValue), Map.of("key", row.key())));
    }

    /** The row, locked until the transaction ends; null when the key is unknown. */
    private Row lock(String key) {
        return jdbc.query(COLUMNS + "WHERE setting_key = ? FOR UPDATE", (rs, i) -> map(rs), key)
            .stream().findFirst().orElse(null);
    }

    private OffsetDateTime now() {
        return OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }

    private static String hash(String value) {
        if (value == null) {
            return null;
        }
        try {
            return HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime at = rs.getObject(column, OffsetDateTime.class);
        return at == null ? null : at.toInstant();
    }

    private static Row map(ResultSet rs) throws SQLException {
        String choices = rs.getString("choices");
        return new Row(rs.getLong("id"), rs.getString("setting_key"), rs.getString("group_code"),
            SettingType.valueOf(rs.getString("value_type")), rs.getString("value"), rs.getString("unit"),
            rs.getBigDecimal("min_value"), rs.getBigDecimal("max_value"),
            choices == null ? List.of() : List.of(choices.split(",")),
            new SettingView.Labels(rs.getString("label_en"), rs.getString("label_si"), rs.getString("label_ta")),
            rs.getBoolean("requires_clinical_approval"), rs.getString("pending_value"),
            rs.getObject("pending_by", Long.class), instant(rs, "pending_at"), instant(rs, "updated_at"),
            rs.getLong("lock_version"));
    }

    private record Pending(Row row, String value) {
    }

    private record Row(long id, String key, String group, SettingType type, String value, String unit, BigDecimal min,
            BigDecimal max, List<String> choices, SettingView.Labels labels, boolean clinical, String pendingValue,
            Long pendingBy, Instant pendingAt, Instant updatedAt, long lockVersion) {

        SettingDefinition definition() {
            return new SettingDefinition(key, type, min, max, unit, choices);
        }

        boolean proposedBy(long userId) {
            return pendingBy != null && pendingBy == userId;
        }

        SettingView view(Boolean pendingByMe) {
            return new SettingView(key, group, type.name(), value, unit, min, max, choices, labels, clinical,
                pendingValue, pendingAt, updatedAt, lockVersion, pendingByMe);
        }
    }
}
