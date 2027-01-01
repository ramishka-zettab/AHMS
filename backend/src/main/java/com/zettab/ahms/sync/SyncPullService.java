package com.zettab.ahms.sync;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.numbering.NumberSequenceService;
import com.zettab.ahms.refdata.ReferenceDataService;
import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.settings.SettingKeys;
import com.zettab.ahms.settings.SettingsService;
import com.zettab.ahms.sync.SyncPull.Change;
import com.zettab.ahms.sync.SyncPull.Response;
import com.zettab.ahms.sync.SyncPull.Snapshots;
import com.zettab.ahms.sync.SyncPull.Window;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * Sends a computer what changed since its cursor (AHMS-19). Change versions are handed out in commit order
 * ({@code V018}), so a change that commits late can never fall behind a cursor already given out.
 */
@Service
public class SyncPullService {

    static final String PULLED_AUDIT = "SYNC_PULLED";
    static final String AUDIT_ENTITY = "sync_pull";

    private final JdbcTemplate jdbc;
    private final DeviceRegistry devices;
    private final SettingsService settings;
    private final ReferenceDataService refData;
    private final AuditService audit;
    private final Clock clock;
    private final JsonMapper json;
    private final Map<String, SyncRecordFeed> feeds = new TreeMap<>();
    private final Map<String, SyncSnapshot> moduleSnapshots = new TreeMap<>();
    private final int pageSize;

    SyncPullService(JdbcTemplate jdbc, DeviceRegistry devices, SettingsService settings,
            ReferenceDataService refData, AuditService audit, Clock clock, JsonMapper json,
            List<SyncRecordFeed> feedBeans, List<SyncSnapshot> snapshotBeans, @Value("${ahms.sync.pull-page-size}") int pageSize) {
        this.jdbc = jdbc;
        this.devices = devices;
        this.settings = settings;
        this.refData = refData;
        this.audit = audit;
        this.clock = clock;
        this.json = json;
        this.pageSize = pageSize;
        for (SyncSnapshot snapshot : snapshotBeans) {
            if (moduleSnapshots.put(snapshot.name(), snapshot) != null) {
                throw new IllegalStateException("Two sync snapshots named " + snapshot.name());
            }
        }
        for (SyncRecordFeed feed : feedBeans) {
            if (feeds.put(feed.entity(), feed) != null) {
                throw new IllegalStateException("Two sync feeds for " + feed.entity());
            }
        }
    }

    /**
     * @param since the cursor from the last pull, or null for the first one
     * @throws AccessDeniedException when the credential is not that of the active device named
     */
    public Response pull(AhmsPrincipal principal, String ipAddress, String deviceId, String credential, String since) {
        if (!devices.accepts(deviceId, credential)) {
            throw new AccessDeniedException("Device is not registered");
        }
        SyncCursor previous = since == null || since.isBlank() ? null : SyncCursor.decode(since);

        Integer months = settings.integer(SettingKeys.OFFLINE_HISTORY_MONTHS).orElse(null);
        List<String> visible = feeds.values().stream().filter(f -> f.visibleTo(principal))
            .map(SyncRecordFeed::entity).toList();
        String monthsKey = months == null ? "-" : months.toString();
        String feedsKey = String.join(",", visible);
        boolean reset = previous != null && (!previous.months().equals(monthsKey)
            || !previous.feeds().equals(feedsKey)
            || !previous.token().equals(tokenOf(previous.version())));
        long after = previous == null || reset ? 0 : previous.version();

        Map<String, Object> modules = new TreeMap<>();
        moduleSnapshots.forEach((name, source) -> modules.put(name, source.load(principal)));
        Snapshots snapshots = new Snapshots(refData.snapshot(), settings.offlineValues(), modules);
        String hash = sha256(json.writeValueAsString(snapshots));
        boolean sendSnapshots = previous == null || reset || !previous.snapshots().equals(hash);

        // Nothing is sent while the window is unset: keeping everything would be the unsafe reading.
        Instant from = months == null ? null
            : clock.instant().atZone(NumberSequenceService.HOSPITAL_ZONE).minusMonths(months).toInstant();
        List<Mark> marks = from == null || visible.isEmpty() ? List.of() : marks(visible, after, from);
        boolean hasMore = marks.size() > pageSize;
        if (hasMore) {
            marks = marks.subList(0, pageSize);
        }
        List<Change> changes = new ArrayList<>(marks.size());
        for (Mark mark : marks) {
            changes.add(new Change(mark.entity(), mark.id(), mark.changedAt(), feeds.get(mark.entity()).load(mark.id())));
        }
        long reached = marks.isEmpty() ? after : marks.getLast().version();

        int snapshotRecords = !sendSnapshots ? 0 : moduleSnapshots.entrySet().stream()
            .mapToInt(s -> s.getValue().patientRecords(modules.get(s.getKey()))).sum();
        if (!changes.isEmpty() || snapshotRecords > 0) {
            // Personal data left the server for this computer: who, which computer and how much, never what.
            audit.record(new AuditEvent(principal.userId(), deviceId, ipAddress, PULLED_AUDIT, AUDIT_ENTITY, deviceId,
                null, null, Map.of("records", String.valueOf(changes.size()),
                    "snapshotRecords", String.valueOf(snapshotRecords))));
        }
        return new Response(new SyncCursor(monthsKey, feedsKey, hash, reached, tokenOf(reached)).encode(), reset, hasMore,
            new Window(months, from), changes, sendSnapshots ? snapshots : null);
    }

    /** One more than a page, so the caller knows whether another one follows. */
    private List<Mark> marks(List<String> entities, long after, Instant from) {
        String slots = String.join(", ", Collections.nCopies(entities.size(), "?"));
        List<Object> args = new ArrayList<>(entities);
        args.add(after);
        args.add(Timestamp.from(from));
        args.add(pageSize + 1);
        return jdbc.query("SELECT entity, entity_id, version, changed_at FROM sync.change_mark WHERE entity IN (" + slots + ") "
            + "AND version > ? AND changed_at >= ? ORDER BY version LIMIT ?",
            (rs, i) -> new Mark(rs.getString("entity"), rs.getLong("entity_id"), rs.getLong("version"),
                rs.getTimestamp("changed_at").toInstant()),
            args.toArray());
    }

    /** {@code -} for version 0 and for a version this database never handed out. */
    private String tokenOf(long version) {
        return jdbc.queryForList("SELECT token::text FROM sync.change_version WHERE version = ?", String.class,
            version).stream().findFirst().orElse("-");
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is always available", e);
        }
    }

    private record Mark(String entity, long id, long version, Instant changedAt) {
    }
}
