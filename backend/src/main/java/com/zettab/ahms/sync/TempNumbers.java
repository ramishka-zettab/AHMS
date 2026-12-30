package com.zettab.ahms.sync;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import java.sql.Array;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

/**
 * The map from the temporary numbers a computer made up offline to the permanent numbers the server issued
 * (AHMS-25, {@code sync.temp_number_map}).
 * <p>
 * The module that registers an offline record calls {@link #map} from its {@link SyncChangeHandler}, inside the
 * change's own transaction, right after it allocated the permanent number (so a refused change leaves no mapping).
 * {@link SyncUploadService} then calls {@link #rewrite} on every later change from the same device, so a visit that
 * names the temporary patient number reaches its module with the patient's PID.
 */
@Service
public class TempNumbers {

    static final String MAPPED_AUDIT = "TEMP_NUMBER_MAPPED";
    static final String REISSUED_AUDIT = "TEMP_NUMBER_REISSUED";
    static final String AUDIT_ENTITY = "temp_number_map";
    static final String CODE_TEMP_REUSED = "TEMP_NUMBER_REUSED";

    private static final String COLUMNS = "id, device_id, doc_type, temp_number, permanent_number, mapped_at, "
        + "reissued_at";

    private final JdbcTemplate jdbc;
    private final AuditService audit;
    private final Clock clock;

    TempNumbers(JdbcTemplate jdbc, AuditService audit, Clock clock) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.clock = clock;
    }

    /**
     * Records that {@code tempNumber}, made by {@code deviceId}, is now {@code permanentNumber}. Saying the same
     * thing twice is harmless.
     *
     * @throws ChangeRejectedException {@code TEMP_NUMBER_REUSED} when the device already mapped that temporary
     *                                 number to a different permanent number
     */
    @Transactional
    public void map(String deviceId, String docType, String tempNumber, String permanentNumber, String userId,
            String ipAddress) {
        List<Long> inserted = jdbc.queryForList(
            "INSERT INTO sync.temp_number_map (device_id, doc_type, temp_number, permanent_number, mapped_by, "
                + "mapped_at) VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT (device_id, temp_number) DO NOTHING RETURNING id",
            Long.class, deviceId, docType, tempNumber, permanentNumber, userId, utc(now()));
        if (inserted.isEmpty()) {
            String existing = jdbc.queryForObject("SELECT permanent_number FROM sync.temp_number_map "
                + "WHERE device_id = ? AND temp_number = ?", String.class, deviceId, tempNumber);
            if (!permanentNumber.equals(existing)) {
                throw new ChangeRejectedException(CODE_TEMP_REUSED);
            }
            return;
        }
        audit.record(new AuditEvent(userId, deviceId, ipAddress, MAPPED_AUDIT, AUDIT_ENTITY,
            Long.toString(inserted.get(0)), null, null,
            Map.of("docType", docType, "tempNumber", tempNumber, "permanentNumber", permanentNumber)));
    }

    /** The payload with every temporary number this device mapped replaced by its permanent number. */
    public JsonNode rewrite(String deviceId, JsonNode payload) {
        Set<String> candidates = TempNumberRewriter.stringValues(payload);
        if (candidates.isEmpty()) {
            return payload;
        }
        Map<String, String> permanentByTemp = new HashMap<>();
        jdbc.query(con -> {
            var statement = con.prepareStatement("SELECT temp_number, permanent_number FROM sync.temp_number_map "
                + "WHERE device_id = ? AND temp_number = ANY (?)");
            Array values = con.createArrayOf("varchar", candidates.toArray());
            statement.setString(1, deviceId);
            statement.setArray(2, values);
            return statement;
        }, rs -> {
            permanentByTemp.put(rs.getString(1), rs.getString(2));
        });
        return TempNumberRewriter.rewrite(payload, permanentByTemp);
    }

    /**
     * The permanent number for a temporary one, for a change that names a record another computer registered
     * (AHMS-116). This computer's own mapping wins; otherwise the number must mean one record only, so that nothing
     * is ever guessed.
     */
    public Optional<String> permanentOf(String deviceId, String docType, String tempNumber) {
        List<String[]> found = jdbc.query("SELECT device_id, permanent_number FROM sync.temp_number_map "
            + "WHERE doc_type = ? AND temp_number = ?", (rs, n) -> new String[] {rs.getString(1), rs.getString(2)},
            docType, tempNumber);
        Optional<String> own = found.stream().filter(row -> row[0].equals(deviceId)).map(row -> row[1]).findFirst();
        if (own.isPresent()) {
            return own;
        }
        List<String> others = found.stream().map(row -> row[1]).distinct().toList();
        return others.size() == 1 ? Optional.of(others.getFirst()) : Optional.empty();
    }

    /** The temporary number each of these permanent numbers had, by permanent number; absent when it had none. */
    public Map<String, String> temporaryOf(String docType, Collection<String> permanentNumbers) {
        Map<String, String> temporary = new HashMap<>();
        if (permanentNumbers.isEmpty()) {
            return temporary;
        }
        String marks = String.join(", ", permanentNumbers.stream().map(n -> "?").toList());
        List<Object> args = new ArrayList<>(List.of(docType));
        args.addAll(permanentNumbers);
        jdbc.query("SELECT permanent_number, temp_number FROM sync.temp_number_map WHERE doc_type = ? "
            + "AND permanent_number IN (" + marks + ") ORDER BY id", rs -> {
                temporary.put(rs.getString(1), rs.getString(2));
            }, args.toArray());
        return temporary;
    }

    /** The mappings for a permanent number whose printed documents still carry the temporary one. */
    public List<TempNumberMapping> pendingFor(String permanentNumber) {
        return jdbc.query("SELECT " + COLUMNS + " FROM sync.temp_number_map WHERE permanent_number = ? "
            + "AND reissued_at IS NULL ORDER BY id", (rs, n) -> mapping(rs), permanentNumber);
    }

    /**
     * Says the printed documents were reissued with the permanent number, so the banner can stop showing it.
     *
     * @throws ResponseStatusException 404 when there is no such mapping, 409 when it was already marked
     */
    @Transactional
    public void markReissued(long id, String userId, String ipAddress) {
        int changed = jdbc.update("UPDATE sync.temp_number_map SET reissued_at = ?, reissued_by = ? "
            + "WHERE id = ? AND reissued_at IS NULL", utc(now()), userId, id);
        if (changed == 0) {
            boolean exists = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM sync.temp_number_map WHERE id = ?)", Boolean.class, id));
            throw new ResponseStatusException(exists ? HttpStatus.CONFLICT : HttpStatus.NOT_FOUND);
        }
        Map<String, String> row = jdbc.queryForObject(
            "SELECT doc_type, temp_number, permanent_number FROM sync.temp_number_map WHERE id = ?",
            (rs, n) -> Map.of("docType", rs.getString(1), "tempNumber", rs.getString(2),
                "permanentNumber", rs.getString(3)), id);
        audit.record(new AuditEvent(userId, null, ipAddress, REISSUED_AUDIT, AUDIT_ENTITY, Long.toString(id), null,
            null, row));
    }

    private static TempNumberMapping mapping(java.sql.ResultSet rs) throws java.sql.SQLException {
        java.sql.Timestamp reissued = rs.getTimestamp("reissued_at");
        return new TempNumberMapping(rs.getLong("id"), rs.getString("device_id"), rs.getString("doc_type"),
            rs.getString("temp_number"), rs.getString("permanent_number"),
            rs.getTimestamp("mapped_at").toInstant(), reissued == null ? null : reissued.toInstant());
    }

    private Instant now() {
        return Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
