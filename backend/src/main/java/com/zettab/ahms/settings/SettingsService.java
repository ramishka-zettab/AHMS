package com.zettab.ahms.settings;

import java.math.BigDecimal;
import java.time.LocalTime;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * How every module reads a setting. Only the value <em>in force</em> is returned, never one waiting for approval.
 * Empty means the hospital has not set it: the caller decides what that means and must fail safe. An unknown key or
 * the wrong type is a programming error and throws. Key names are in {@link SettingKeys}.
 * <p>
 * Values come from one in-memory copy that is dropped when a change commits. The application runs as one instance.
 */
@Service
public class SettingsService {

    private final JdbcTemplate jdbc;
    private final AtomicReference<Map<String, Entry>> cache = new AtomicReference<>();
    /** Bumped on every drop, so a slow reader cannot keep data it loaded before a change committed. */
    private final AtomicLong generation = new AtomicLong();
    /** One instance, so registering it twice in a transaction is one registration. */
    private final TransactionSynchronization dropOnCompletion = new TransactionSynchronization() {
        @Override
        public void afterCompletion(int status) {
            drop();
        }
    };

    SettingsService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** A TEXT, EMAIL or CHOICE setting. */
    public Optional<String> text(String key) {
        return read(key, Function.identity(), SettingType.TEXT, SettingType.EMAIL, SettingType.CHOICE);
    }

    public Optional<Integer> integer(String key) {
        return read(key, Integer::valueOf, SettingType.INTEGER);
    }

    /** For a key built from an admin's list code: empty when there is no such setting or it is not set. */
    public Optional<Integer> integerIfDefined(String key) {
        return current().containsKey(key) ? integer(key) : Optional.empty();
    }

    public Optional<BigDecimal> decimal(String key) {
        return read(key, BigDecimal::new, SettingType.DECIMAL);
    }

    /** A TIME_LIST setting, in ascending order. */
    public Optional<List<LocalTime>> times(String key) {
        return read(key, value -> Arrays.stream(value.split(",")).map(LocalTime::parse).toList(),
            SettingType.TIME_LIST);
    }

    /**
     * The values in force that an offline computer keeps (AHMS-19), by key. Every signed-in user gets these, so the
     * sign-in security policy stays on the server; the screen lock time is the one a computer needs.
     */
    public List<SettingInForce> offlineValues() {
        return jdbc.query("SELECT setting_key, value_type, value, unit FROM core.setting "
            + "WHERE group_code <> 'SECURITY' OR setting_key = ? ORDER BY setting_key",
            (rs, i) -> new SettingInForce(rs.getString("setting_key"), rs.getString("value_type"),
                rs.getString("value"), rs.getString("unit")), SettingKeys.SECURITY_IDLE_TIMEOUT);
    }

    /**
     * Called by whoever changes a value in force. Inside a transaction the copy is dropped when it ends, not before,
     * so other requests keep the committed value until then.
     */
    void dropCacheAfterCommit() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(dropOnCompletion);
        } else {
            drop();
        }
    }

    private synchronized void drop() {
        generation.incrementAndGet();
        cache.set(null);
    }

    private <T> Optional<T> read(String key, Function<String, T> parse, SettingType... allowed) {
        Entry entry = current().get(key);
        if (entry == null || !Arrays.asList(allowed).contains(entry.type())) {
            throw new IllegalArgumentException("No setting of this type: " + key);
        }
        return Optional.ofNullable(entry.value()).map(parse);
    }

    private Map<String, Entry> current() {
        // A transaction that is changing settings sees its own uncommitted rows, which must not be kept.
        if (TransactionSynchronizationManager.isSynchronizationActive()
                && TransactionSynchronizationManager.getSynchronizations().contains(dropOnCompletion)) {
            return load();
        }
        Map<String, Entry> cached = cache.get();
        if (cached != null) {
            return cached;
        }
        long before = generation.get();
        Map<String, Entry> loaded = load();
        // A REPEATABLE READ or stricter caller may be reading an old snapshot, so its load is not kept.
        if (TransactionSynchronizationManager.getCurrentTransactionIsolationLevel() == null) {
            // The lock is not held while loading: a committing thread must never wait for a database read.
            synchronized (this) {
                if (generation.get() == before) {
                    cache.set(loaded);
                }
            }
        }
        return loaded;
    }

    private Map<String, Entry> load() {
        Map<String, Entry> values = new HashMap<>();
        jdbc.query("SELECT setting_key, value_type, value FROM core.setting", rs -> {
            values.put(rs.getString("setting_key"),
                new Entry(SettingType.valueOf(rs.getString("value_type")), rs.getString("value")));
        });
        return values;
    }

    private record Entry(SettingType type, String value) {
    }
}
