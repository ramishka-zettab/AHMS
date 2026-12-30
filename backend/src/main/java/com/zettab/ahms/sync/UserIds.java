package com.zettab.ahms.sync;

import java.util.regex.Pattern;

/** The user ids a held entry names. Whoever sealed the entry wrote them, so they need not be real accounts. */
final class UserIds {

    /**
     * As a signed-in user's id is written. Another spelling of a number ("007") is nobody's: it would pass the check
     * that the reviewer is not the author and still load that account.
     */
    private static final Pattern ACCOUNT = Pattern.compile("[1-9][0-9]{0,17}");

    private UserIds() {
    }

    /** The id as an account's number, or null. */
    static Long accountNumber(String userId) {
        return ACCOUNT.matcher(userId).matches() ? Long.valueOf(userId) : null;
    }
}
