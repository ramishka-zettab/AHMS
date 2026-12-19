package com.zettab.ahms.audit;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

class AuditHasherTest {

    private static final Instant AT = Instant.parse("2026-12-19T10:15:30.123456Z");
    private static final String PREV = "a".repeat(64);
    private static final String HASH_A = "b".repeat(64);
    private static final String HASH_B = "c".repeat(64);

    private static AuditEvent event() {
        return new AuditEvent("user-1", "dev-1", "10.0.0.1", "PATIENT_RECORD_VIEWED", "patient", "P-1",
            HASH_A, HASH_B, Map.of("reason", "R1"));
    }

    private static String hashOf(AuditEvent e) {
        return AuditHasher.hash(PREV, AT, e, AuditHasher.detailsJson(e.details()));
    }

    @Test
    void sameInputGivesTheSameLowercaseSha256Hex() {
        String hash = hashOf(event());
        assertThat(hash).matches("[0-9a-f]{64}").isEqualTo(hashOf(event()));
    }

    @Test
    void genesisIs64Zeros() {
        assertThat(AuditHasher.GENESIS).isEqualTo("0".repeat(64));
    }

    @Test
    void nullAndEmptyAreDifferent() {
        AuditEvent withNull = new AuditEvent("u", null, null, "A", "e", null, null, null, null);
        AuditEvent withEmpty = new AuditEvent("u", "", "", "A", "e", "", null, null, null);
        assertThat(hashOf(withNull)).isNotEqualTo(hashOf(withEmpty));
    }

    @Test
    void emptyDetailsAndNoDetailsAreDifferent() {
        AuditEvent none = new AuditEvent("u", null, null, "A", "e", null, null, null, null);
        AuditEvent empty = new AuditEvent("u", null, null, "A", "e", null, null, null, Map.of());
        assertThat(hashOf(none)).isNotEqualTo(hashOf(empty));
    }

    @Test
    void fieldBoundariesCannotBeShifted() {
        AuditEvent one = new AuditEvent("ab", "c", null, "A", "e", null, null, null, null);
        AuditEvent two = new AuditEvent("a", "bc", null, "A", "e", null, null, null, null);
        assertThat(hashOf(one)).isNotEqualTo(hashOf(two));
    }

    @Test
    void changingAnyFieldChangesTheHash() {
        String base = hashOf(event());
        Map<String, UnaryOperator<AuditEvent>> changes = new LinkedHashMap<>();
        changes.put("userId", e -> new AuditEvent("x", e.deviceId(), e.ipAddress(), e.action(), e.entity(),
            e.entityId(), e.beforeHash(), e.afterHash(), e.details()));
        changes.put("deviceId", e -> new AuditEvent(e.userId(), "x", e.ipAddress(), e.action(), e.entity(),
            e.entityId(), e.beforeHash(), e.afterHash(), e.details()));
        changes.put("ipAddress", e -> new AuditEvent(e.userId(), e.deviceId(), "x", e.action(), e.entity(),
            e.entityId(), e.beforeHash(), e.afterHash(), e.details()));
        changes.put("action", e -> new AuditEvent(e.userId(), e.deviceId(), e.ipAddress(), "x", e.entity(),
            e.entityId(), e.beforeHash(), e.afterHash(), e.details()));
        changes.put("entity", e -> new AuditEvent(e.userId(), e.deviceId(), e.ipAddress(), e.action(), "x",
            e.entityId(), e.beforeHash(), e.afterHash(), e.details()));
        changes.put("entityId", e -> new AuditEvent(e.userId(), e.deviceId(), e.ipAddress(), e.action(),
            e.entity(), "x", e.beforeHash(), e.afterHash(), e.details()));
        changes.put("beforeHash", e -> new AuditEvent(e.userId(), e.deviceId(), e.ipAddress(), e.action(),
            e.entity(), e.entityId(), HASH_B, e.afterHash(), e.details()));
        changes.put("afterHash", e -> new AuditEvent(e.userId(), e.deviceId(), e.ipAddress(), e.action(),
            e.entity(), e.entityId(), e.beforeHash(), HASH_A, e.details()));
        changes.put("details", e -> new AuditEvent(e.userId(), e.deviceId(), e.ipAddress(), e.action(),
            e.entity(), e.entityId(), e.beforeHash(), e.afterHash(), Map.of("reason", "R2")));

        changes.forEach((field, change) ->
            assertThat(hashOf(change.apply(event()))).as(field).isNotEqualTo(base));
    }

    @Test
    void changingTheTimeChangesTheHashAtMicrosecondPrecision() {
        AuditEvent e = event();
        String later = AuditHasher.hash(PREV, AT.plusNanos(1000), e, AuditHasher.detailsJson(e.details()));
        assertThat(later).isNotEqualTo(hashOf(e));
    }

    @Test
    void differentPreviousHashChangesTheHash() {
        AuditEvent e = event();
        String other = AuditHasher.hash("d".repeat(64), AT, e, AuditHasher.detailsJson(e.details()));
        assertThat(other).isNotEqualTo(hashOf(e));
    }

    @Test
    void detailsKeyOrderDoesNotMatter() {
        Map<String, String> ab = new LinkedHashMap<>();
        ab.put("a", "1");
        ab.put("b", "2");
        Map<String, String> ba = new LinkedHashMap<>();
        ba.put("b", "2");
        ba.put("a", "1");
        assertThat(AuditHasher.detailsJson(ab)).isEqualTo(AuditHasher.detailsJson(ba)).isEqualTo("{\"a\":\"1\",\"b\":\"2\"}");
    }

    @Test
    void noDetailsIsNullJson() {
        assertThat(AuditHasher.detailsJson(null)).isNull();
    }
}
