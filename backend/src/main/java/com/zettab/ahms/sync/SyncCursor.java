package com.zettab.ahms.sync;

import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Where a computer got to. Opaque to the client, and grants nothing: scope is checked on every pull.
 *
 * @param months    the window the copy was built with
 * @param feeds     the kinds of record the user could hold
 * @param snapshots hash of the reference data and settings last sent
 * @param version   the last change version received
 * @param token     that version's random token, or {@code -} for version 0
 */
record SyncCursor(String months, String feeds, String snapshots, long version, String token) {

    private static final int MAX_LENGTH = 500;
    private static final Pattern TEXT =
        Pattern.compile("1\\|([0-9]{1,9}|-)\\|([a-z_,]*)\\|([0-9a-f]{64})\\|([0-9]{1,18})\\|([0-9a-f-]{1,36})");

    String encode() {
        String text = String.join("|", "1", months, feeds, snapshots, Long.toString(version), token);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    /** @throws InvalidInputException when the server did not write this */
    static SyncCursor decode(String cursor) {
        if (cursor.length() <= MAX_LENGTH) {
            try {
                Matcher m = TEXT.matcher(new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8));
                if (m.matches()) {
                    return new SyncCursor(m.group(1), m.group(2), m.group(3), Long.parseLong(m.group(4)),
                        m.group(5));
                }
            } catch (IllegalArgumentException e) {
                // Not Base64: refused below like any other foreign text.
            }
        }
        throw new InvalidInputException(List.of(FieldIssue.of("since", "Pattern")));
    }
}
