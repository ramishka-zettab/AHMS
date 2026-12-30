package com.zettab.ahms.sync;

import java.sql.Array;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The changes held sealed for review (AHMS-273, {@code sync.held_change}). Callers hold the device's cursor row and a
 * transaction.
 */
@Component
class HeldChanges {

    static final String OPEN = "OPEN";
    static final String BY_AUTHOR = "BY_AUTHOR";
    private static final int MAX_TYPE = 100;

    private final JdbcTemplate jdbc;
    private final RecoveryKeys keys;
    private final JsonMapper json;

    HeldChanges(JdbcTemplate jdbc, RecoveryKeys keys, JsonMapper json) {
        this.jdbc = jdbc;
        this.keys = keys;
        this.json = json;
    }

    record Held(long seq, String authorId, String status) { }

    record NewHeld(String deviceId, String idempotencyKey, long seq, String authorId, String senderId,
            String changeType, String tempNumber, OffsetDateTime eventAt, OffsetDateTime enteredAt,
            OffsetDateTime receivedAt, SealedCopy sealed) { }

    Optional<Held> find(String deviceId, String idempotencyKey) {
        return jdbc.query("SELECT seq, author_id, status FROM sync.held_change "
                + "WHERE device_id = ? AND idempotency_key = ?",
            (rs, n) -> new Held(rs.getLong("seq"), rs.getString("author_id"), rs.getString("status")),
            deviceId, idempotencyKey).stream().findFirst();
    }

    /**
     * What is in the copy, or empty when this server cannot use it: recovery is off, the key is unknown, the copy does
     * not belong to {@code binding}, or its content is not a {@link HeldCopy}.
     */
    Optional<HeldCopy> open(SealedCopy copy, SealedCopy.Binding binding) {
        if (keys.current().isEmpty()) {
            return Optional.empty();
        }
        try {
            JsonNode entry = json.readTree(keys.open(copy, binding));
            JsonNode type = entry.path("type");
            JsonNode previousSeq = entry.path("previousSeq");
            if (!type.isString() || type.asString().isBlank() || type.asString().length() > MAX_TYPE
                    || type.asString().indexOf('\u0000') >= 0
                    || !previousSeq.isIntegralNumber() || !previousSeq.canConvertToLong()
                    || previousSeq.asLong() < 0 || previousSeq.asLong() >= binding.seq()
                    || isMissing(entry, "payload") || isMissing(entry, "eventAt") || isMissing(entry, "enteredAt")) {
                return Optional.empty();
            }
            return Optional.of(new HeldCopy(type.asString(), entry.get("payload"), entry.get("eventAt"),
                entry.get("enteredAt"), previousSeq.asLong()));
        } catch (IllegalArgumentException | JacksonException e) {
            // Dropped on purpose: a parser's message may quote the entry.
            return Optional.empty();
        }
    }

    private static boolean isMissing(JsonNode entry, String field) {
        JsonNode value = entry.get(field);
        return value == null || value.isNull();
    }

    void insert(NewHeld held) {
        jdbc.update("INSERT INTO sync.held_change (device_id, idempotency_key, seq, author_id, sender_id, "
            + "change_type, temp_number, event_at, entered_at, received_at, sealed_copy) "
            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb)",
            held.deviceId(), held.idempotencyKey(), held.seq(), held.authorId(), held.senderId(), held.changeType(),
            held.tempNumber(), held.eventAt(), held.enteredAt(), held.receivedAt(),
            json.writeValueAsString(held.sealed()));
    }

    /** The author's own upload settled it: the copy is no longer needed. */
    void settleByAuthor(String deviceId, String idempotencyKey, String authorId, OffsetDateTime at, String code,
            String entityId) {
        jdbc.update("UPDATE sync.held_change SET status = ?, settled_by = ?, settled_at = ?, result_code = ?, "
            + "entity_id = ?, sealed_copy = NULL WHERE device_id = ? AND idempotency_key = ?",
            BY_AUTHOR, authorId, at, code, entityId, deviceId, idempotencyKey);
    }

    /** Whether one of these values is the temporary number of an earlier registration that is still held. */
    boolean waitsFor(String deviceId, long seq, Set<String> values) {
        if (values.isEmpty()) {
            return false;
        }
        return Boolean.TRUE.equals(jdbc.query(con -> {
            var statement = con.prepareStatement("SELECT EXISTS (SELECT 1 FROM sync.held_change "
                + "WHERE device_id = ? AND status = 'OPEN' AND seq < ? AND temp_number = ANY (?))");
            Array array = con.createArrayOf("varchar", values.toArray());
            statement.setString(1, deviceId);
            statement.setLong(2, seq);
            statement.setArray(3, array);
            return statement;
        }, rs -> rs.next() && rs.getBoolean(1)));
    }
}
