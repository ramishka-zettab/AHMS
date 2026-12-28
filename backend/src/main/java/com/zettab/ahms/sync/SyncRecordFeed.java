package com.zettab.ahms.sync;

import com.zettab.ahms.security.AhmsPrincipal;

/**
 * How one kind of record reaches a computer's offline copy (AHMS-19). The module that owns the records registers one
 * bean per kind, so its own scope rule and record shape are used. Changes are noticed by database triggers that call
 * {@code sync.mark_change} with the same {@link #entity()} name; records are never deleted.
 */
public interface SyncRecordFeed {

    /** The kind of record, for example {@code patient}. Unique across feeds; letters and underscores only. */
    String entity();

    /** Whether this user may hold these records at all. Asked on every pull; no means not one row is sent. */
    boolean visibleTo(AhmsPrincipal principal);

    /** The record as it is now. */
    Object load(long id);
}
