package com.zettab.ahms.audit;

import com.zettab.ahms.shared.paging.PageQuery;
import com.zettab.ahms.shared.paging.PageResult;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Reads the audit log for viewers: search, one entry, and a CSV export that is itself audited. */
@Service
public class AuditLogQueryService {

    static final String EXPORT_ACTION = "AUDIT_LOG_EXPORTED";
    static final String EXPORT_ENTITY = "audit_event";
    static final String DETAIL_USER_FILTER = "userFilter";
    static final String DETAIL_FROM = "from";
    static final String DETAIL_TO = "to";
    static final String DETAIL_TEXT_SEARCH = "textSearch";
    static final String TRUE = "true";

    /** Rows fetched per round trip while exporting; the result is streamed, never loaded as a whole. */
    private static final int FETCH_SIZE = 1_000;

    private static final String COLUMNS =
        "id, at, user_id, device_id, ip_address, action, entity, entity_id, before_hash, after_hash, "
            + "details::text AS details";

    private static final RowMapper<AuditLogEntry> ENTRY = AuditLogQueryService::mapEntry;

    private final JdbcTemplate jdbc;
    private final JdbcTemplate streamingJdbc;
    private final AuditService audit;
    private final TransactionTemplate recordTx;
    private final TransactionTemplate streamTx;

    AuditLogQueryService(DataSource dataSource, AuditService audit, PlatformTransactionManager txManager) {
        this.jdbc = new JdbcTemplate(dataSource);
        this.streamingJdbc = new JdbcTemplate(dataSource);
        this.streamingJdbc.setFetchSize(FETCH_SIZE);
        this.audit = audit;
        this.recordTx = new TransactionTemplate(txManager);
        this.recordTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.streamTx = new TransactionTemplate(txManager);
        this.streamTx.setReadOnly(true);
    }

    /** Matching rows, newest first. */
    public PageResult<AuditLogEntry> search(AuditLogFilter filter, PageQuery page) {
        Where where = where(filter);
        Long total = jdbc.queryForObject("SELECT count(*) FROM audit.audit_event" + where.sql(), Long.class,
            where.params().toArray());
        List<Object> params = new ArrayList<>(where.params());
        params.add(page.size());
        params.add((long) page.page() * page.size());
        List<AuditLogEntry> items = jdbc.query("SELECT " + COLUMNS + " FROM audit.audit_event" + where.sql()
            + " ORDER BY id DESC LIMIT ? OFFSET ?", ENTRY, params.toArray());
        return PageResult.of(items, page, total == null ? 0 : total);
    }

    public Optional<AuditLogEntry> find(long id) {
        return jdbc.query("SELECT " + COLUMNS + " FROM audit.audit_event WHERE id = ?", ENTRY, id).stream()
            .findFirst();
    }

    /**
     * Records the export in the audit log (committed on its own first, so it is logged even if the download breaks),
     * then streams the matching rows, oldest first, as CSV. Details name only the filters used, never the search text.
     */
    public void exportCsv(AuditLogFilter filter, String actorUserId, String ipAddress, Writer out) {
        recordTx.executeWithoutResult(status -> audit.record(new AuditEvent(actorUserId, null, ipAddress,
            EXPORT_ACTION, EXPORT_ENTITY, null, null, null, exportDetails(filter))));
        Where where = where(filter);
        streamTx.executeWithoutResult(status -> {
            try {
                AuditCsv.writeHeader(out);
                streamingJdbc.query("SELECT " + COLUMNS + " FROM audit.audit_event" + where.sql() + " ORDER BY id",
                    rs -> {
                        try {
                            AuditCsv.writeRow(out, mapEntry(rs, 0));
                        } catch (IOException e) {
                            throw new UncheckedIOException(e);
                        }
                    }, where.params().toArray());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }

    private static Map<String, String> exportDetails(AuditLogFilter filter) {
        Map<String, String> details = new LinkedHashMap<>();
        if (filter.userId() != null) {
            details.put(DETAIL_USER_FILTER, filter.userId());
        }
        if (filter.from() != null) {
            details.put(DETAIL_FROM, filter.from().toString());
        }
        if (filter.to() != null) {
            details.put(DETAIL_TO, filter.to().toString());
        }
        if (filter.q() != null) {
            details.put(DETAIL_TEXT_SEARCH, TRUE);
        }
        return details;
    }

    private record Where(String sql, List<Object> params) {
    }

    private static Where where(AuditLogFilter filter) {
        List<String> conditions = new ArrayList<>();
        List<Object> params = new ArrayList<>();
        if (filter.userId() != null) {
            conditions.add("user_id = ?");
            params.add(filter.userId());
        }
        if (filter.from() != null) {
            conditions.add("at >= ?");
            params.add(filter.from().atOffset(ZoneOffset.UTC));
        }
        if (filter.to() != null) {
            conditions.add("at < ?");
            params.add(filter.to().atOffset(ZoneOffset.UTC));
        }
        String pattern = filter.qPattern();
        if (pattern != null) {
            conditions.add("(action ILIKE ? ESCAPE '\\' OR entity ILIKE ? ESCAPE '\\' "
                + "OR entity_id ILIKE ? ESCAPE '\\' OR user_id ILIKE ? ESCAPE '\\')");
            for (int i = 0; i < 4; i++) {
                params.add(pattern);
            }
        }
        String sql = conditions.isEmpty() ? "" : " WHERE " + String.join(" AND ", conditions);
        return new Where(sql, params);
    }

    private static AuditLogEntry mapEntry(ResultSet rs, int rowNum) throws SQLException {
        Instant at = rs.getTimestamp("at").toInstant();
        return new AuditLogEntry(rs.getLong("id"), at, rs.getString("user_id"), rs.getString("device_id"),
            rs.getString("ip_address"), rs.getString("action"), rs.getString("entity"), rs.getString("entity_id"),
            rs.getString("before_hash"), rs.getString("after_hash"), rs.getString("details"));
    }
}
