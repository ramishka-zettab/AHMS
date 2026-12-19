package com.zettab.ahms.audit;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;
import tools.jackson.databind.json.JsonMapper;

/**
 * The hash chain rule: {@code hash = SHA-256(prevHash + canonical(row))}, written as lowercase hex.
 *
 * <p>The canonical form writes each field as {@code <length>:<value>;} and a null as {@code -;}, so null and empty
 * differ and a value cannot slide into its neighbour. Keep this class stable: changing it breaks every stored hash.
 */
final class AuditHasher {

    /** The {@code prev_hash} of the first row in the chain. */
    static final String GENESIS = "0".repeat(64);

    private static final String ALGORITHM = "SHA-256";
    private static final String NULL_MARK = "-;";
    private static final long NANOS_PER_MICRO = 1_000L;
    private static final long MICROS_PER_SECOND = 1_000_000L;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private AuditHasher() {
    }

    /** The details as JSON text with keys in sorted order, or null when there are none. */
    static String detailsJson(Map<String, String> details) {
        return details == null ? null : JSON.writeValueAsString(new TreeMap<>(details));
    }

    /** Whole microseconds since the epoch: the precision PostgreSQL stores. */
    static long epochMicros(Instant at) {
        Instant micros = at.truncatedTo(ChronoUnit.MICROS);
        return micros.getEpochSecond() * MICROS_PER_SECOND + micros.getNano() / NANOS_PER_MICRO;
    }

    /**
     * @param detailsJson the exact JSON text that is (or will be) stored; passed in separately so the verifier
     *                    can hash the stored text without parsing it
     */
    static String hash(String prevHash, Instant at, AuditEvent event, String detailsJson) {
        StringBuilder canonical = new StringBuilder(prevHash);
        append(canonical, Long.toString(epochMicros(at)));
        append(canonical, event.userId());
        append(canonical, event.deviceId());
        append(canonical, event.ipAddress());
        append(canonical, event.action());
        append(canonical, event.entity());
        append(canonical, event.entityId());
        append(canonical, event.beforeHash());
        append(canonical, event.afterHash());
        append(canonical, detailsJson);
        return sha256Hex(canonical.toString());
    }

    private static void append(StringBuilder out, String value) {
        if (value == null) {
            out.append(NULL_MARK);
        } else {
            out.append(value.length()).append(':').append(value).append(';');
        }
    }

    private static String sha256Hex(String text) {
        try {
            byte[] digest = MessageDigest.getInstance(ALGORITHM).digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(ALGORITHM + " is required by the JDK", e);
        }
    }
}
