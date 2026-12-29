package com.zettab.ahms.sync;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import com.zettab.ahms.shared.paging.PageQuery;
import com.zettab.ahms.shared.paging.PageResult;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Keeps and settles the clashes found by the upload. A full {@code conflict.resolve} grant sees that every clash
 * exists; a limited one sees only the clashes of records the user may see. Values are shown, and a clash decided,
 * only by someone who may see the record.
 */
@Service
public class ConflictService {

    static final String PERMISSION = "conflict.resolve";
    private static final String AUDIT_ENTITY = "sync_conflict";
    private static final int REFERENCE_MAX = 100;
    private static final String OPEN = "OPEN";
    private static final String RESOLVED = "RESOLVED";
    private static final String COLUMNS = "id, kind, status, change_type, entity, entity_id, device_id, "
        + "server_device_id, user_id, event_at, created_at, device_values::text AS device_values, "
        + "server_values::text AS server_values, resolution, device_fields, correction_ref, resolved_by, resolved_at";

    private final JdbcTemplate jdbc;
    private final AuditService audit;
    private final Clock clock;
    private final JsonMapper json;
    private final DeviceEdits edits;
    private final Map<String, SyncConflictHandler> handlers = new HashMap<>();

    ConflictService(JdbcTemplate jdbc, AuditService audit, Clock clock, JsonMapper json, DeviceEdits edits,
            List<SyncConflictHandler> handlerBeans) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.clock = clock;
        this.json = json;
        this.edits = edits;
        for (SyncConflictHandler handler : handlerBeans) {
            if (handlers.put(handler.entity(), handler) != null) {
                throw new IllegalStateException("Two conflict handlers for entity " + handler.entity());
            }
        }
    }

    /** Stores a clash inside the upload's transaction. */
    void record(ConflictDraft draft, String userId, String deviceId, String ip, String idempotencyKey,
            String changeType, Instant eventAt) {
        String serverDevice = draft.serverVersion() == null ? null
            : edits.writerOf(draft.entity(), draft.entityId(), draft.serverVersion()).orElse(null);
        Long id = jdbc.queryForObject("INSERT INTO sync.conflict (device_id, idempotency_key, user_id, change_type, "
            + "kind, entity, entity_id, base_version, server_version, server_device_id, device_values, "
            + "server_values, event_at, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?, ?) "
            + "RETURNING id", Long.class, deviceId, idempotencyKey, userId, changeType, draft.kind().name(),
            draft.entity(), draft.entityId(), draft.baseVersion(), draft.serverVersion(), serverDevice,
            json.writeValueAsString(draft.deviceValues()), json.writeValueAsString(draft.serverValues()),
            eventAt.atOffset(ZoneOffset.UTC), now());
        audit.record(new AuditEvent(userId, deviceId, ip, "SYNC_CONFLICT_CREATED", AUDIT_ENTITY, String.valueOf(id),
            null, null, Map.of("kind", draft.kind().name(), "entity", draft.entity(), "recordId", draft.entityId())));
    }

    /** Oldest first. */
    @Transactional(readOnly = true)
    public PageResult<ConflictView> list(String status, PageQuery page, AhmsPrincipal principal) {
        if (!OPEN.equals(status) && !RESOLVED.equals(status)) {
            throw invalid("status");
        }
        List<Object> args = new ArrayList<>(List.of(status));
        String where = " FROM sync.conflict WHERE status = ?";
        if (principal.isLimited(PERMISSION)) {
            List<String> visible = handlers.values().stream().filter(h -> h.canView(principal))
                .map(SyncConflictHandler::entity).toList();
            if (visible.isEmpty()) {
                return PageResult.of(List.of(), page, 0);
            }
            // Only marks are joined into the text; the names are bound.
            where += " AND entity IN (" + visible.stream().map(e -> "?").collect(Collectors.joining(", ")) + ")";
            args.addAll(visible);
        }
        Long total = jdbc.queryForObject("SELECT count(*)" + where, Long.class, args.toArray());
        args.add(page.size());
        args.add((long) page.page() * page.size());
        List<ConflictView> items = jdbc.query("SELECT " + COLUMNS + where + " ORDER BY id LIMIT ? OFFSET ?",
            (rs, n) -> view(read(rs), principal, false), args.toArray());
        return PageResult.of(items, page, total == null ? 0 : total);
    }

    @Transactional
    public ConflictView get(long id, AhmsPrincipal principal, String ip) {
        Row row = find(id, principal, false);
        ConflictView view = view(row, principal, true);
        if (!view.valuesHidden()) {
            audit.record(new AuditEvent(principal.userId(), null, ip, "SYNC_CONFLICT_VIEWED", AUDIT_ENTITY,
                String.valueOf(id), null, null, Map.of("entity", row.entity(), "recordId", row.entityId())));
        }
        return view;
    }

    @Transactional
    public ConflictView resolve(long id, ConflictResolution request, AhmsPrincipal principal, String ip) {
        Row row = find(id, principal, true);
        SyncConflictHandler handler = handlers.get(row.entity());
        if (handler == null || !handler.canView(principal)) {
            throw new AccessDeniedException("the user may not see this record");
        }
        if (!OPEN.equals(row.status())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
        boolean record = ConflictKind.RECORD.name().equals(row.kind());
        String choice = request.choice();
        List<String> fields = List.of();
        String reference = null;
        if (record && ("KEEP_SERVER".equals(choice) || "KEEP_DEVICE".equals(choice) || "MERGE".equals(choice))) {
            fields = applyRecord(row, handler, request, principal, ip);
        } else if (!record && "CORRECTED".equals(choice)) {
            reference = request.correctionRef();
            if (reference == null || reference.isBlank() || reference.length() > REFERENCE_MAX
                    || reference.indexOf('\u0000') >= 0) {
                throw invalid("correctionRef");
            }
            handler.verifyCorrection(new SyncConflictHandler.Clash(row.id(), row.entityId(), row.createdAt(),
                row.deviceValues(), row.serverValues()), reference, principal);
        } else {
            throw invalid("choice");
        }
        jdbc.update("UPDATE sync.conflict SET status = 'RESOLVED', resolution = ?, device_fields = ?, "
            + "correction_ref = ?, resolved_by = ?, resolved_at = ? WHERE id = ?", choice,
            fields.isEmpty() ? null : String.join(",", fields), reference, principal.userId(), now(), id);
        Map<String, String> details = new HashMap<>(Map.of("resolution", choice, "entity", row.entity(),
            "recordId", row.entityId()));
        if (!fields.isEmpty()) {
            details.put("fields", String.join(",", fields));
        }
        if (reference != null) {
            details.put("correctionRef", reference);
        }
        audit.record(new AuditEvent(principal.userId(), null, ip, "SYNC_CONFLICT_RESOLVED", AUDIT_ENTITY,
            String.valueOf(id), null, null, details));
        return view(find(id, principal, false), principal, true);
    }

    /** Returns the fields taken from the device. */
    private List<String> applyRecord(Row row, SyncConflictHandler handler, ConflictResolution request,
            AhmsPrincipal principal, String ip) {
        SyncConflictHandler.Current current = handler.current(row.entityId())
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT));
        if (request.serverVersion() == null) {
            throw invalid("serverVersion");
        }
        if (request.serverVersion() != current.version()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
        if ("KEEP_SERVER".equals(request.choice())) {
            return List.of();
        }
        List<String> fields;
        if ("MERGE".equals(request.choice())) {
            fields = request.deviceFields();
            if (fields == null || fields.isEmpty()
                    || !fields.stream().allMatch(f -> f != null && row.deviceValues().containsKey(f))) {
                throw invalid("deviceFields");
            }
            fields = fields.stream().distinct().toList();
        } else {
            fields = row.deviceValues().keySet().stream()
                .filter(f -> !Objects.equals(row.deviceValues().get(f), current.values().get(f))).sorted().toList();
        }
        if (!fields.isEmpty()) {
            Map<String, String> merged = new LinkedHashMap<>(current.values());
            fields.forEach(f -> merged.put(f, row.deviceValues().get(f)));
            handler.apply(row.entityId(), merged, fields, current.version(), principal, ip);
        }
        return fields;
    }

    /** 404 also for a clash a limited grant does not cover, so its existence is not revealed. */
    private Row find(long id, AhmsPrincipal principal, boolean lock) {
        Row row = jdbc.query("SELECT " + COLUMNS + " FROM sync.conflict WHERE id = ?" + (lock ? " FOR UPDATE" : ""),
            (rs, n) -> read(rs), id).stream().findFirst()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        SyncConflictHandler handler = handlers.get(row.entity());
        if (principal.isLimited(PERMISSION) && (handler == null || !handler.canView(principal))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return row;
    }

    private ConflictView view(Row row, AhmsPrincipal principal, boolean full) {
        SyncConflictHandler handler = handlers.get(row.entity());
        boolean visible = handler != null && handler.canView(principal);
        SyncConflictHandler.Current current = visible ? handler.current(row.entityId()).orElse(null) : null;
        boolean values = visible && full;
        return new ConflictView(row.id(), row.kind(), row.status(), row.changeType(), row.entity(), row.entityId(),
            current == null ? null : current.label(), row.deviceId(), row.serverDeviceId(), row.userId(),
            row.eventAt(), row.createdAt(), !visible, values ? row.deviceValues() : null,
            values ? row.serverValues() : null, values && current != null ? current.values() : null,
            values && current != null ? current.version() : null, row.resolution(), row.deviceFields(),
            row.correctionRef(), row.resolvedBy(), row.resolvedAt());
    }

    private Row read(ResultSet rs) throws SQLException {
        String fields = rs.getString("device_fields");
        return new Row(rs.getLong("id"), rs.getString("kind"), rs.getString("status"), rs.getString("change_type"),
            rs.getString("entity"), rs.getString("entity_id"), rs.getString("device_id"),
            rs.getString("server_device_id"), rs.getString("user_id"),
            rs.getObject("event_at", OffsetDateTime.class), rs.getObject("created_at", OffsetDateTime.class),
            values(rs.getString("device_values")), values(rs.getString("server_values")), rs.getString("resolution"),
            fields == null ? List.of() : List.of(fields.split(",")), rs.getString("correction_ref"),
            rs.getString("resolved_by"), rs.getObject("resolved_at", OffsetDateTime.class));
    }

    private Map<String, String> values(String text) {
        return json.readValue(text, new TypeReference<LinkedHashMap<String, String>>() { });
    }

    private OffsetDateTime now() {
        return Instant.now(clock).truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
    }

    private static InvalidInputException invalid(String field) {
        return new InvalidInputException(List.of(FieldIssue.of(field, "invalid")));
    }

    private record Row(long id, String kind, String status, String changeType, String entity, String entityId,
            String deviceId, String serverDeviceId, String userId, OffsetDateTime eventAt, OffsetDateTime createdAt,
            Map<String, String> deviceValues, Map<String, String> serverValues, String resolution,
            List<String> deviceFields, String correctionRef, String resolvedBy, OffsetDateTime resolvedAt) {
    }
}
