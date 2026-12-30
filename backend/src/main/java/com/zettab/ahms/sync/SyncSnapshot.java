package com.zettab.ahms.sync;

import com.zettab.ahms.security.AhmsPrincipal;

/**
 * A short list a module keeps on every computer and sends in full whenever it changes, for data that no time window
 * should drop (AHMS-100: the doctors). One bean per list.
 */
public interface SyncSnapshot {

    /** The name the computer stores it under. Unique across snapshots. */
    String name();

    /**
     * The list as this user may hold it, or null when they may not, which empties the computer's copy. The same data
     * must give the same JSON, or it is sent again on every pull.
     */
    Object load(AhmsPrincipal principal);

    /**
     * How many patients {@code loaded}, as returned by {@link #load}, identifies; 0 when it holds no patient data.
     * Sending such a list is audited with this count.
     */
    default int patientRecords(Object loaded) {
        return 0;
    }
}
