package com.zettab.ahms.sync;

import com.zettab.ahms.refdata.RefSnapshot;
import com.zettab.ahms.settings.SettingInForce;
import java.time.Instant;
import java.util.List;

/** What a computer pulls down. */
public final class SyncPull {

    private SyncPull() {
    }

    /**
     * @param cursor    send back as {@code since} next time
     * @param reset     the computer must first drop its copy of the records: what it may hold has changed
     * @param hasMore   pull again with {@code cursor} now
     * @param snapshots reference data and settings in full, or null when the computer already has them
     */
    public record Response(String cursor, boolean reset, boolean hasMore, Window window, List<Change> changes,
            Snapshots snapshots) {
    }

    /**
     * @param historyMonths the {@code offline.history_months} setting; null when unset, and then no records are sent
     * @param from          records unchanged since before this are not sent
     */
    public record Window(Integer historyMonths, Instant from) {
    }

    /** One record as it is now. The same id again replaces the earlier copy. */
    public record Change(String entity, long id, Object data) {
    }

    public record Snapshots(RefSnapshot referenceData, List<SettingInForce> settings) {
    }
}
