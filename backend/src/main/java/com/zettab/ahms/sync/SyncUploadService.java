package com.zettab.ahms.sync;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import com.zettab.ahms.sync.SyncUpload.Change;
import com.zettab.ahms.sync.SyncUpload.Request;
import com.zettab.ahms.sync.SyncUpload.Response;
import com.zettab.ahms.sync.SyncUpload.Result;
import com.zettab.ahms.sync.SyncUpload.Status;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Takes uploaded offline changes from a device: ordered by the device's running number (per author when the device
 * says which number was that author's previous one), safe to repeat (every
 * change has an idempotency key) and resumable (send the batch again, settled changes just answer again).
 *
 * <p>A change the sender did not enter, or cannot read, comes as a {@link SealedCopy} and is held, not applied
 * ({@link HeldChanges}, AHMS-273). Anyone can seal a copy in another's name, so a held change is unverified: it lets
 * its author's series continue, but never refuses a readable upload.
 *
 * <p>Each change settles in its own transaction, together with its idempotency row, the device cursor and its
 * audit row, so a cut connection or a crash never leaves a change half done. Concurrent uploads from one device
 * queue on the cursor row.
 */
@Service
public class SyncUploadService {

    static final String APPLIED_AUDIT = "SYNC_CHANGE_APPLIED";
    static final String REJECTED_AUDIT = "SYNC_CHANGE_REJECTED";
    static final String HELD_AUDIT = "SYNC_CHANGE_HELD";
    static final String AUDIT_ENTITY = "sync_change";

    static final String CODE_FORBIDDEN = "FORBIDDEN";
    static final String CODE_VALIDATION_FAILED = "VALIDATION_FAILED";
    static final String CODE_UNKNOWN_TYPE = "UNKNOWN_CHANGE_TYPE";
    static final String CODE_KEY_REUSED = "IDEMPOTENCY_KEY_REUSED";
    static final String CODE_SEQUENCE_USED = "SEQUENCE_ALREADY_USED";
    static final String CODE_SEQUENCE_GAP = "SEQUENCE_GAP";
    static final String CODE_INVALID_TIME = "INVALID_TIME";
    static final String CODE_EARLIER_STOPPED = "EARLIER_CHANGE_STOPPED";
    static final String CODE_SERVER_ERROR = "SERVER_ERROR";
    static final String CODE_CANNOT_OPEN = "CANNOT_OPEN";
    static final String CODE_WAITS_FOR_HELD = "WAITS_FOR_HELD_CHANGE";

    private static final int MAX_TEXT = 100;
    /**
     * A patient's temporary number as a computer makes it, {@code TMP-REC1-0001} (frontend {@code PATIENT_TEMP_SPEC}):
     * the only kind of temporary number a later change can wait for.
     */
    private static final String PATIENT_TEMP_NUMBER = "TMP-%s-[0-9]{4,}";
    private static final Logger LOG = LoggerFactory.getLogger(SyncUploadService.class);

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final AuditService audit;
    private final Clock clock;
    private final DeviceRegistry devices;
    private final TempNumbers tempNumbers;
    private final ConflictService conflicts;
    private final HeldChanges heldChanges;
    private final JsonMapper json;
    private final List<PostUploadCheck> postUploadChecks;
    private final Map<String, SyncChangeHandler> handlers = new HashMap<>();
    private final int maxBatchSize;
    private final int maxSealedCopyLength;
    private final Duration futureTolerance;
    private final Instant earliestTime;

    SyncUploadService(JdbcTemplate jdbc, PlatformTransactionManager txManager, AuditService audit, Clock clock,
            DeviceRegistry devices, TempNumbers tempNumbers, ConflictService conflicts, HeldChanges heldChanges,
            JsonMapper json,
            List<PostUploadCheck> postUploadChecks, List<SyncChangeHandler> handlerBeans,
            @Value("${ahms.sync.max-batch-size}") int maxBatchSize,
            @Value("${ahms.sync.max-sealed-copy-length}") int maxSealedCopyLength,
            @Value("${ahms.sync.future-tolerance}") Duration futureTolerance,
            @Value("${ahms.sync.earliest-time}") Instant earliestTime) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(txManager);
        this.audit = audit;
        this.clock = clock;
        this.devices = devices;
        this.tempNumbers = tempNumbers;
        this.conflicts = conflicts;
        this.heldChanges = heldChanges;
        this.json = json;
        this.postUploadChecks = postUploadChecks;
        this.maxBatchSize = maxBatchSize;
        this.maxSealedCopyLength = maxSealedCopyLength;
        this.futureTolerance = futureTolerance;
        this.earliestTime = earliestTime;
        for (SyncChangeHandler handler : handlerBeans) {
            if (handlers.put(handler.changeType(), handler) != null) {
                throw new IllegalStateException("Two sync handlers for change type " + handler.changeType());
            }
        }
    }

    /**
     * Settles or holds the batch in order and stops at the first change that cannot be settled now.
     *
     * @throws InvalidInputException when the batch itself is malformed
     * @throws AccessDeniedException when the credential is not that of the active device named, or a change entered
     *                               by someone other than the signed-in user has no sealed copy; nothing is recorded
     */
    public Response upload(AhmsPrincipal principal, String ipAddress, String credential, Request request) {
        validate(principal.userId(), request);
        if (!devices.accepts(request.deviceId(), credential)) {
            throw new AccessDeniedException("Device is not registered");
        }
        // Permission and audit below name the signed-in user, so only the author may have a change applied (AHMS-260);
        // anyone else may only hand over the sealed copy, which is held (AHMS-273).
        if (!request.changes().stream()
                .allMatch(c -> c.sealed() != null || c.enteredBy().equals(principal.userId()))) {
            throw new AccessDeniedException("A change was entered by another user");
        }
        List<Result> results = new ArrayList<>();
        boolean stopped = false;
        for (Change change : request.changes()) {
            if (stopped) {
                results.add(new Result(change.seq(), Status.NOT_PROCESSED, CODE_EARLIER_STOPPED, null, false));
                continue;
            }
            try {
                Settled settled;
                try {
                    settled = tx.execute(s -> settle(principal, ipAddress, request.deviceId(), change, null, null));
                } catch (ChangeRejectedException | InvalidInputException | AccessDeniedException e) {
                    // A module refusal is final. Its work was rolled back with that transaction; settle the
                    // refusal in a new one, so it never blocks the changes behind it.
                    // A clash is stored with the refusal, in the same transaction, so it cannot be lost.
                    String code = refusalCode(e);
                    ConflictDraft clash = e instanceof SyncConflictException found ? found.draft() : null;
                    settled = tx.execute(s -> settle(principal, ipAddress, request.deviceId(), change, code, clash));
                }
                results.add(settled.result());
                stopped = settled.stop();
                runPostUploadChecks(principal, request.deviceId(), change, settled.result());
            } catch (RuntimeException e) {
                // Class only: the message of a database or module error can hold patient data.
                LOG.error("Sync change seq {} from a device failed: {}", change.seq(), e.getClass().getName());
                results.add(new Result(change.seq(), Status.ERROR, CODE_SERVER_ERROR, null, false));
                stopped = true;
            }
        }
        try {
            devices.recordUpload(request.deviceId());
        } catch (RuntimeException e) {
            // Bookkeeping only: every change above is already committed, so never turn that into a failed upload.
            LOG.error("Could not mark the upload time of a device: {}", e.getClass().getName());
        }
        return new Response(request.deviceId(), lastSeq(request.deviceId()), results);
    }

    /**
     * @param moduleRefusal null on the first try; the module's rejection code when the change is settled again as
     *                      rejected after the module refused it
     * @param clash         what to keep for a person to decide, when the refusal is a conflict; else null
     */
    private Settled settle(AhmsPrincipal principal, String ip, String deviceId, Change change,
            String moduleRefusal, ConflictDraft clash) {
        jdbc.update("INSERT INTO sync.device_cursor (device_id, last_seq, updated_at) VALUES (?, 0, ?) "
            + "ON CONFLICT (device_id) DO NOTHING", deviceId, utc(now()));
        long last = jdbc.queryForObject("SELECT last_seq FROM sync.device_cursor WHERE device_id = ? FOR UPDATE",
            Long.class, deviceId);
        boolean copy = isCopy(principal.userId(), change);
        List<HeldChanges.Held> held = heldChanges.find(deviceId, change.idempotencyKey());
        String copyHash = change.sealed() == null ? null : sha256(json.writeValueAsString(change.sealed()));
        String hash = copy ? null : sha256(change.payload().toString());

        List<Stored> known = jdbc.query(
            "SELECT seq, payload_hash, status, result_code, entity_id, user_id FROM sync.idempotency "
                + "WHERE device_id = ? AND idempotency_key = ?",
            (rs, n) -> new Stored(rs.getLong("seq"), rs.getString("payload_hash"), rs.getString("status"),
                rs.getString("result_code"), rs.getString("entity_id"), rs.getString("user_id")),
            deviceId, change.idempotencyKey());
        if (!known.isEmpty()) {
            Stored stored = known.get(0);
            // A copy, and a change decided from a copy, cannot be compared by the hash of a readable payload.
            boolean compareHash = !copy
                && held.stream().noneMatch(h -> HeldChanges.APPROVED.equals(h.status()));
            if (stored.seq() != change.seq() || (copy && !stored.userId().equals(change.enteredBy()))
                    || (compareHash && !stored.payloadHash().equals(hash))) {
                return refusedWithoutRecord(change, CODE_KEY_REUSED);
            }
            boolean hideRecord = (copy || !held.isEmpty()) && !stored.userId().equals(principal.userId());
            return new Settled(new Result(change.seq(), Status.valueOf(stored.status()), stored.code(),
                hideRecord ? null : stored.entityId(), true), false);
        }
        if (copy) {
            // A copy never stops the batch: whatever needs this change is refused as a gap by its own number.
            return isStored(held, change, copyHash) ? heldAnswer(change, true)
                : hold(principal, ip, deviceId, change, copyHash, false);
        }
        boolean ownHeld = held.stream().anyMatch(h -> HeldChanges.OPEN.equals(h.status()) && h.seq() == change.seq()
            && h.authorId().equals(principal.userId()));
        String order =
            orderRefusal(principal.userId(), deviceId, change.seq(), change.previousSeq(), last, ownHeld);
        if (CODE_SEQUENCE_GAP.equals(order)) {
            return new Settled(new Result(change.seq(), Status.NOT_PROCESSED, order, null, false), true);
        }
        if (order != null) {
            return refusedWithoutRecord(change, order);
        }

        SyncChangeHandler handler = handlers.get(change.type());
        Instant eventAt = parseTime(change.eventAt());
        Instant enteredAt = parseTime(change.enteredAt());
        String refusal = null;
        String entityId = null;
        if (moduleRefusal != null) {
            refusal = moduleRefusal;
        } else if (outsideWindow(eventAt) || outsideWindow(enteredAt)) {
            // First, so no other refusal tries to store a time PostgreSQL cannot hold (only INVALID_TIME stores NULL).
            refusal = CODE_INVALID_TIME;
        } else if (handler == null) {
            refusal = CODE_UNKNOWN_TYPE;
        } else if (!principal.holds(handler.requiredPermission())) {
            refusal = CODE_FORBIDDEN;
        } else if (waitsForHeld(deviceId, change, handler)) {
            // Its handler would refuse it for good: the record it names does not exist until the held one is decided.
            return waiting(principal, ip, deviceId, change, held, copyHash);
        } else {
            // A temporary number this device already got a permanent number for is swapped before the module sees
            // the change (unless the handler registers the record and maps the number itself). The idempotency hash above was taken from the payload as sent, so a repeat still matches.
            JsonNode payload = handler.remapsTempNumbers()
                ? tempNumbers.rewrite(deviceId, change.payload()) : change.payload();
            ChangeContext context =
                new ChangeContext(principal, deviceId, change.seq(), ip, payload, eventAt, enteredAt);
            entityId = handler.apply(context);   // a ChangeRejectedException rolls this transaction back
        }

        Status status = refusal == null ? Status.APPLIED : Status.REJECTED;
        String refusedNumber =
            status == Status.REJECTED ? heldTempNumber(deviceId, handler, change.payload()) : null;
        record(principal, ip, deviceId, change, eventAt, enteredAt, hash, status, refusal, entityId, refusedNumber);
        if (!held.isEmpty()) {
            heldChanges.settleByAuthor(deviceId, change.idempotencyKey(), principal.userId(), utc(now()), refusal,
                entityId);
        }
        if (clash != null) {
            conflicts.record(clash, principal.userId(), deviceId, ip, change.idempotencyKey(), change.type(),
                eventAt);
        }
        return new Settled(new Result(change.seq(), status, refusal, entityId, false), false);
    }

    /** Whether the payload names the record of a held registration, other than one this change registers itself. */
    private boolean waitsForHeld(String deviceId, Change change, SyncChangeHandler handler) {
        Set<String> values = TempNumberRewriter.stringValues(change.payload());
        String own = handler.ownTempNumber(change.payload());
        if (own != null) {
            values.remove(own);
        }
        return heldChanges.waitsFor(deviceId, change.seq(), change.enteredBy(), values);
    }

    /**
     * A readable change that uses a held registration: held too when it brings a copy. Either way the batch stops, so
     * nothing of the author's overtakes it.
     */
    private Settled waiting(AhmsPrincipal principal, String ip, String deviceId, Change change,
            List<HeldChanges.Held> held, String copyHash) {
        if (change.sealed() == null) {
            return new Settled(
                new Result(change.seq(), Status.NOT_PROCESSED, CODE_WAITS_FOR_HELD, null, false), true);
        }
        Settled kept = isStored(held, change, copyHash) ? heldAnswer(change, true)
            : hold(principal, ip, deviceId, change, copyHash, true);
        return new Settled(kept.result(), true);
    }

    /** Whether exactly this copy, for this number and author, is already held. */
    private static boolean isStored(List<HeldChanges.Held> held, Change change, String copyHash) {
        return held.stream().anyMatch(h -> h.copyHash().equals(copyHash) && h.seq() == change.seq()
            && h.authorId().equals(change.enteredBy()));
    }

    /**
     * Keeps the sealed copy for review. What is stored about it is read from the opened copy, never from the request.
     *
     * @param inOrder whether the change was already found in order; else the number in the copy is checked
     */
    private Settled hold(AhmsPrincipal principal, String ip, String deviceId, Change change, String copyHash,
            boolean inOrder) {
        HeldCopy entry = heldChanges.open(change.sealed(), new SealedCopy.Binding(deviceId, change.seq(),
            change.idempotencyKey(), change.enteredBy())).orElse(null);
        if (entry == null) {
            return new Settled(new Result(change.seq(), Status.NOT_PROCESSED, CODE_CANNOT_OPEN, null, false), false);
        }
        if (!inOrder) {
            String order =
                // A copy names its previous number, so the computer-wide series does not apply to it.
                orderRefusal(change.enteredBy(), deviceId, change.seq(), entry.previousSeq(), 0, false);
            if (CODE_SEQUENCE_GAP.equals(order)) {
                return new Settled(new Result(change.seq(), Status.NOT_PROCESSED, order, null, false), false);
            }
            if (order != null) {
                return refusedWithoutRecord(change, order);
            }
        }
        SyncChangeHandler handler = handlers.get(entry.type());
        Instant eventAt = parseTime(entry.eventAt());
        Instant enteredAt = parseTime(entry.enteredAt());
        heldChanges.insert(new HeldChanges.NewHeld(deviceId, change.idempotencyKey(), change.seq(),
            change.enteredBy(), principal.userId(), entry.type(),
            heldTempNumber(deviceId, handler, entry.payload()),
            outsideWindow(eventAt) ? null : utc(eventAt), outsideWindow(enteredAt) ? null : utc(enteredAt),
            utc(now()), change.sealed(), copyHash));

        Map<String, String> details = new HashMap<>();
        details.put("changeType", entry.type());
        details.put("seq", Long.toString(change.seq()));
        details.put("authorId", change.enteredBy());
        // Only times that read as times: anything else in the copy could be part of the entry.
        if (eventAt != null) {
            details.put("eventAt", eventAt.toString());
        }
        if (enteredAt != null) {
            details.put("enteredAt", enteredAt.toString());
        }
        audit.record(new AuditEvent(principal.userId(), deviceId, ip, HELD_AUDIT, AUDIT_ENTITY,
            change.idempotencyKey(), null, null, details));
        return heldAnswer(change, false);
    }

    /**
     * A registration's temporary number, only in the patient form of this computer. A held copy is unverified: a
     * claimed "number" such as a sex code or a walk-in token would hold back every change that has it.
     */
    private static String heldTempNumber(String deviceId, SyncChangeHandler handler, JsonNode payload) {
        String temp = handler == null ? null : handler.ownTempNumber(payload);
        return temp != null && temp.matches(PATIENT_TEMP_NUMBER.formatted(Pattern.quote(deviceId))) ? temp : null;
    }

    private static Settled heldAnswer(Change change, boolean replayed) {
        return new Settled(new Result(change.seq(), Status.HELD, null, null, replayed), false);
    }

    /** Sent to be held, not applied: with a copy, by someone who did not enter it or cannot read it. */
    private static boolean isCopy(String userId, Change change) {
        return change.sealed() != null
            && (!userId.equals(change.enteredBy()) || change.payload() == null || change.payload().isNull());
    }

    /**
     * Null when the change is next in order, else {@code SEQUENCE_GAP} or {@code SEQUENCE_ALREADY_USED}. Call it
     * while holding the device's cursor row, so no other upload can settle a number in between.
     *
     * @param last the number up to which every change of the device is settled; used without {@code previousSeq}
     * @param held whether this is the upload of an entry the user has held: later ones of theirs may have settled
     *             since, so only its own number being settled makes it used
     */
    private String orderRefusal(String userId, String deviceId, long seq, Long previousSeq, long last,
            boolean held) {
        if (previousSeq == null) {
            // A device that does not name the previous number: one unbroken series for the whole computer.
            if (seq <= last) {
                return CODE_SEQUENCE_USED;
            }
            return seq > last + 1 ? CODE_SEQUENCE_GAP : null;
        }
        // One series per author, so a colleague's waiting change holds up nobody.
        long settled = jdbc.queryForObject(
            "SELECT coalesce(max(seq), 0) FROM sync.idempotency WHERE device_id = ? AND user_id = ?", Long.class,
            deviceId, userId);
        // An open held number after it lets the series continue; it never moves the series by itself.
        if (previousSeq > settled && !heldChanges.isOpenOf(deviceId, userId, previousSeq)) {
            return CODE_SEQUENCE_GAP;
        }
        boolean passed = !held && (previousSeq < settled || seq <= settled);
        return passed || isSettled(deviceId, seq) ? CODE_SEQUENCE_USED : null;
    }

    /**
     * The number up to which nothing is missing. It stops at a number another author has not uploaded yet, so a
     * higher number, however large, never moves it past what a device without {@code previousSeq} may still send.
     */
    private long unbrokenUpTo(String deviceId) {
        long reached = jdbc.queryForObject("SELECT last_seq FROM sync.device_cursor WHERE device_id = ?", Long.class,
            deviceId);
        while (isSettled(deviceId, reached + 1)) {
            reached++;
        }
        return reached;
    }

    private boolean isSettled(String deviceId, long seq) {
        return jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM sync.idempotency WHERE device_id = ? AND seq = ?)",
            Boolean.class, deviceId, seq);
    }

    /** After an applied change committed (not a repeat of a settled one): never fails the upload. */
    private void runPostUploadChecks(AhmsPrincipal principal, String deviceId, Change change, Result result) {
        if (result.status() != Status.APPLIED || result.replayed()) {
            return;
        }
        PostUploadCheck.AppliedChange applied = new PostUploadCheck.AppliedChange(deviceId, change.type(),
            result.entityId(), principal.userId());
        for (PostUploadCheck check : postUploadChecks) {
            try {
                check.afterApplied(applied);
            } catch (RuntimeException e) {
                // Class only: the message of a module error can hold patient data.
                LOG.error("A post-upload check failed for change seq {}: {}", change.seq(), e.getClass().getName());
            }
        }
    }

    private void record(AhmsPrincipal principal, String ip, String deviceId, Change change, Instant eventAt,
            Instant enteredAt, String hash, Status status, String code, String entityId, String tempNumber) {
        Instant received = now();
        jdbc.update("INSERT INTO sync.idempotency (device_id, idempotency_key, seq, change_type, payload_hash, "
            + "status, result_code, entity_id, event_at, entered_at, received_at, user_id, temp_number) "
            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            deviceId, change.idempotencyKey(), change.seq(), change.type(), hash, status.name(), code, entityId,
            storableTime(code, eventAt), storableTime(code, enteredAt), utc(received),
            principal.userId(), tempNumber);
        jdbc.update("UPDATE sync.device_cursor SET last_seq = ?, updated_at = ? WHERE device_id = ?",
            unbrokenUpTo(deviceId), utc(received), deviceId);

        Map<String, String> details = new HashMap<>();
        details.put("changeType", change.type());
        details.put("seq", Long.toString(change.seq()));
        details.put("eventAt", auditText(change.eventAt()));
        details.put("enteredAt", auditText(change.enteredAt()));
        if (entityId != null) {
            details.put("recordId", entityId);
        }
        if (code != null) {
            details.put("code", code);
        }
        audit.record(new AuditEvent(principal.userId(), deviceId, ip,
            status == Status.APPLIED ? APPLIED_AUDIT : REJECTED_AUDIT, AUDIT_ENTITY, change.idempotencyKey(), null,
            null, details));
    }

    /** A clash that cannot be stored (the key or the number belongs to another change): answered, not recorded. */
    private static Settled refusedWithoutRecord(Change change, String code) {
        return new Settled(new Result(change.seq(), Status.REJECTED, code, null, false), false);
    }

    /** The module's own code, or the standard one when a module service refused through its usual exceptions. */
    private static String refusalCode(RuntimeException e) {
        if (e instanceof ChangeRejectedException rejected) {
            return rejected.code();
        }
        return e instanceof AccessDeniedException ? CODE_FORBIDDEN : CODE_VALIDATION_FAILED;
    }

    private long lastSeq(String deviceId) {
        List<Long> rows = jdbc.queryForList("SELECT last_seq FROM sync.device_cursor WHERE device_id = ?",
            Long.class, deviceId);
        return rows.isEmpty() ? 0 : rows.get(0);
    }

    /**
     * The time as a point in time, or null when the value is not text, or the text is not ISO-8601 or beyond what
     * {@link Instant} holds.
     */
    static Instant parseTime(JsonNode node) {
        if (node == null || !node.isString()) {
            return null;
        }
        try {
            return Instant.parse(node.asString());
        } catch (DateTimeException e) {
            return null;
        }
    }

    /** A time as sent (its JSON when it is not text), cut so an oversized value cannot bloat the audit row. */
    static String auditText(JsonNode node) {
        String text = node.isString() ? node.asString() : node.toString();
        return text.length() > MAX_TEXT ? text.substring(0, MAX_TEXT) : text;
    }

    /**
     * Unreadable (null), before the earliest accepted time (that time itself is fine) or too far ahead of the
     * server clock.
     */
    private boolean outsideWindow(Instant time) {
        return time == null || time.isBefore(earliestTime) || time.isAfter(now().plus(futureTolerance));
    }

    /**
     * What goes into the idempotency row. A time that cannot be read or is outside the window may be beyond what
     * PostgreSQL stores, so an INVALID_TIME refusal keeps NULL for it (the audit row still has it as sent); every
     * other time is stored.
     */
    private OffsetDateTime storableTime(String code, Instant time) {
        return CODE_INVALID_TIME.equals(code) && outsideWindow(time) ? null : utc(time);
    }

    private Instant now() {
        return Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    private void validate(String userId, Request request) {
        List<FieldIssue> issues = new ArrayList<>();
        if (request == null || isUnusable(request.deviceId()) || request.deviceId().length() > MAX_TEXT) {
            issues.add(FieldIssue.of("deviceId", "NotBlank"));
        }
        List<Change> changes = request == null ? null : request.changes();
        if (changes == null || changes.isEmpty()) {
            issues.add(FieldIssue.of("changes", "NotEmpty"));
        } else if (changes.size() > maxBatchSize) {
            issues.add(FieldIssue.of("changes", "Size"));
        } else {
            Set<String> keys = new HashSet<>();
            long previous = 0;
            for (int i = 0; i < changes.size(); i++) {
                Change c = changes.get(i);
                String at = "changes[" + i + "].";
                if (c == null) {
                    issues.add(FieldIssue.of("changes[" + i + "]", "NotNull"));
                    continue;
                }
                if (c.seq() == null || c.seq() < 1 || c.seq() <= previous) {
                    issues.add(FieldIssue.of(at + "seq", "Min"));
                } else {
                    previous = c.seq();
                }
                if (isUnusable(c.idempotencyKey()) || c.idempotencyKey().length() > MAX_TEXT
                        || !keys.add(c.idempotencyKey())) {
                    issues.add(FieldIssue.of(at + "idempotencyKey", "NotBlank"));
                }
                if (c.previousSeq() != null && (c.previousSeq() < 0
                        || (c.seq() != null && c.previousSeq() >= c.seq()))) {
                    issues.add(FieldIssue.of(at + "previousSeq", "Min"));
                }
                if (isUnusable(c.enteredBy()) || c.enteredBy().length() > MAX_TEXT) {
                    issues.add(FieldIssue.of(at + "enteredBy", "NotBlank"));
                    continue;
                }
                if (c.sealed() != null && length(c.sealed()) > maxSealedCopyLength) {
                    issues.add(FieldIssue.of(at + "sealed", "Size"));
                }
                if (isCopy(userId, c)) {
                    continue;   // the rest is read from the copy
                }
                if (isUnusable(c.type()) || c.type().length() > MAX_TEXT) {
                    issues.add(FieldIssue.of(at + "type", "NotBlank"));
                }
                if (c.eventAt() == null || c.eventAt().isNull()) {
                    issues.add(FieldIssue.of(at + "eventAt", "NotNull"));
                }
                if (c.enteredAt() == null || c.enteredAt().isNull()) {
                    issues.add(FieldIssue.of(at + "enteredAt", "NotNull"));
                }
                if (c.payload() == null || c.payload().isNull()) {
                    issues.add(FieldIssue.of(at + "payload", "NotNull"));
                }
            }
        }
        if (!issues.isEmpty()) {
            throw new InvalidInputException(issues);
        }
    }

    private static long length(SealedCopy copy) {
        return Stream.of(copy.keyId(), copy.wrappedKey(), copy.iv(), copy.data())
            .filter(Objects::nonNull).mapToLong(String::length).sum();
    }

    /**
     * Blank, or holding a NUL character. PostgreSQL cannot store a NUL, so the change would fail on every retry
     * (AHMS-275).
     */
    private static boolean isUnusable(String value) {
        return value == null || value.isBlank() || value.indexOf('\u0000') >= 0;
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is always available", e);
        }
    }

    private record Stored(long seq, String payloadHash, String status, String code, String entityId, String userId) { }

    private record Settled(Result result, boolean stop) { }
}
