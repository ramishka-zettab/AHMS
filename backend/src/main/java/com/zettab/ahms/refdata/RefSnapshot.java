package com.zettab.ahms.refdata;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

/**
 * Every list at one moment. {@code version} changes whenever any list changes, so clients (and the offline pull)
 * can ask "has anything changed since version X" and skip the download.
 */
public record RefSnapshot(String version, List<RefList> lists) {

    static RefSnapshot of(List<RefList> lists) {
        StringBuilder text = new StringBuilder();
        for (RefList list : lists) {
            text.append(list.key()).append('|').append(list.name()).append('\n');
            for (RefItem item : list.items()) {
                text.append(item.code()).append('|').append(item.labels().en()).append('|')
                    .append(item.labels().si()).append('|').append(item.labels().ta()).append('|')
                    .append(item.sortOrder()).append('|').append(item.active()).append('\n');
            }
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.toString().getBytes(StandardCharsets.UTF_8));
            return new RefSnapshot(HexFormat.of().formatHex(digest, 0, 8), lists);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is always available", e);
        }
    }

    /** The same snapshot without deactivated items, for forms. The version stays that of the full data. */
    RefSnapshot activeOnly() {
        return new RefSnapshot(version, lists.stream().map(RefList::activeOnly).toList());
    }
}
