package com.zettab.ahms.refdata;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

/**
 * Reads and changes the lookup lists. Reads come from an in-memory copy that is rebuilt after any committed change.
 * Items are never deleted and their codes never change (the database enforces both); an admin deactivates instead.
 */
@Service
public class ReferenceDataService {

    private final JdbcTemplate jdbc;
    private final AuditService audit;
    private final AtomicReference<RefSnapshot> cache = new AtomicReference<>();
    /** Bumped on every invalidation, so a slow reader cannot store data it loaded before a change committed. */
    private final AtomicLong generation = new AtomicLong();

    ReferenceDataService(JdbcTemplate jdbc, AuditService audit) {
        this.jdbc = jdbc;
        this.audit = audit;
    }

    /** All lists, including deactivated items. */
    public synchronized RefSnapshot snapshot() {
        RefSnapshot current = cache.get();
        if (current == null) {
            long before = generation.get();
            current = load();
            if (generation.get() == before) {
                cache.set(current);
            }
        }
        return current;
    }

    /** All lists with active items only: what a form needs. */
    public RefSnapshot activeSnapshot() {
        return snapshot().activeOnly();
    }

    public Optional<RefList> find(String key) {
        return snapshot().lists().stream().filter(l -> l.key().equals(key)).findFirst();
    }

    /** Whether the list has this item and it is in use. */
    public boolean isActive(String listKey, String code) {
        return find(listKey).stream().flatMap(list -> list.items().stream())
            .anyMatch(item -> item.active() && item.code().equals(code));
    }

    @Transactional
    public RefItem addItem(String listKey, NewRefItem request, String actor, String ip) {
        RefList list = find(listKey).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        RefLabels labels = request.labels().normalised();
        int sortOrder = request.sortOrder() != null ? request.sortOrder()
            : list.items().stream().mapToInt(RefItem::sortOrder).max().orElse(0) + 10;
        try {
            jdbc.update("INSERT INTO core.ref_item (list_id, code, label_en, label_si, label_ta, sort_order) "
                    + "SELECT id, ?::varchar, ?::varchar, ?::varchar, ?::varchar, ?::integer FROM core.ref_list WHERE list_key = ?",
                request.code(), labels.en(), labels.si(), labels.ta(), sortOrder, listKey);
        } catch (DuplicateKeyException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
        audit.record(new AuditEvent(actor, null, ip, "REFERENCE_ITEM_ADDED", "ref_item",
            listKey + "/" + request.code(), null, null, Map.of("list", listKey, "code", request.code())));
        invalidateAfterCommit();
        return new RefItem(request.code(), labels, sortOrder, true);
    }

    @Transactional
    public RefItem updateItem(String listKey, String code, RefItemChange change, String actor, String ip) {
        RefLabels labels = change.labels().normalised();
        int rows = jdbc.update("UPDATE core.ref_item SET label_en = ?, label_si = ?, label_ta = ?, sort_order = ?, "
                + "active = ?, updated_at = now() WHERE code = ? "
                + "AND list_id = (SELECT id FROM core.ref_list WHERE list_key = ?)",
            labels.en(), labels.si(), labels.ta(), change.sortOrder(), change.active(), code, listKey);
        if (rows == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        audit.record(new AuditEvent(actor, null, ip, "REFERENCE_ITEM_CHANGED", "ref_item", listKey + "/" + code,
            null, null, Map.of("list", listKey, "code", code, "active", String.valueOf(change.active()))));
        invalidateAfterCommit();
        return new RefItem(code, labels, change.sortOrder(), change.active());
    }

    /** Drops the in-memory copy so the next read goes to the database (used by tests that write SQL directly). */
    void reload() {
        invalidate();
    }

    private void invalidateAfterCommit() {
        invalidate();   // also now, so a read inside this transaction is not served stale
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    invalidate();
                }
            });
        }
    }

    private synchronized void invalidate() {
        generation.incrementAndGet();
        cache.set(null);
    }

    private RefSnapshot load() {
        Map<String, List<RefItem>> items = new LinkedHashMap<>();
        Map<String, String> names = new LinkedHashMap<>();
        jdbc.query("SELECT list_key, name FROM core.ref_list ORDER BY list_key", rs -> {
            names.put(rs.getString("list_key"), rs.getString("name"));
            items.put(rs.getString("list_key"), new ArrayList<>());
        });
        jdbc.query("SELECT l.list_key, i.code, i.label_en, i.label_si, i.label_ta, i.sort_order, i.active "
            + "FROM core.ref_item i JOIN core.ref_list l ON l.id = i.list_id ORDER BY l.list_key, i.sort_order, i.code",
            rs -> {
                items.get(rs.getString("list_key")).add(new RefItem(rs.getString("code"),
                    new RefLabels(rs.getString("label_en"), rs.getString("label_si"), rs.getString("label_ta")),
                    rs.getInt("sort_order"), rs.getBoolean("active")));
            });
        List<RefList> lists = new ArrayList<>();
        names.forEach((key, name) -> lists.add(new RefList(key, name, List.copyOf(items.get(key)))));
        return RefSnapshot.of(lists);
    }
}
