package com.zettab.ahms.sync;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.security.PrincipalLoader;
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
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Takes uploaded offline changes from a device: ordered by the device's running number (per author when the device
 * says which number was that author's previous one), safe to repeat (every
 * change has an idempotency key) and resumable (send the batch again, settled changes just answer again).
 *
 * <p>A change the sender did not enter, or cannot read, comes as a {@link SealedCopy} and is held, not applied
 * ({@link HeldChanges}, AHMS-273). Anyone can seal a copy in another's name, so a held change is unverified: it lets
 * its author's series continue, but never refuses a readable upload. An administrator approves or refuses held changes
 * ({@link HeldReviewService}); an approval is applied here, as the author, by the same steps as an upload.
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
    static final String HELD_APPROVED_AUDIT = "SYNC_HELD_APPROVED";
    static final String HELD_REFUSED_AUDIT = "SYNC_HELD_REFUSED";
    static final String HELD_ENTITY = "sync_held_change";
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
    static final String CODE_REFUSED_BY_REVIEW = "REFUSED_BY_REVIEW";
    static final String CODE_WAITS_FOR_EARLIER = "WAITS_FOR_EARLIER";
    static final String CODE_AUTHOR_UNKNOWN = "AUTHOR_UNKNOWN";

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
    private final PrincipalLoader principals;
    private final JsonMapper json;
    private final List<PostUploadCheck> postUploadChecks;
    private final Map<String, SyncChangeHandler> handlers = new HashMap<>();
    private final int maxBatchSize;
    private final int maxSealedCopyLength;
    private final Duration futureTolerance;
    private final Instant earliestTime;

    SyncUploadService(JdbcTemplate jdbc, PlatformTransactionManager txManager, AuditService audit, Clock clock,
            DeviceRegistry devices, TempNumbers tempNumbers, ConflictService conflicts, HeldChanges heldChanges,
            PrincipalLoader principals, JsonMapper json,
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
        this.principals = principals;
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
                if (settled.result().status() == Status.APPLIED && !settled.result().replayed()) {
                    runPostUploadChecks(principal.userId(), request.deviceId(), change, settled.result().entityId());
                }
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
        long last = lockCursor(deviceId);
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
        if (copy && answersForItself(held, change, copyHash)) {
            return stored(held, change, copyHash).orElseThrow();
        }
        if (!known.isEmpty()) {
            Stored stored = known.get(0);
            // A copy has no readable payload to compare. A readable change is compared also after an approval: what was
            // approved may be a forged copy, which must not answer for the real entry.
            if (stored.seq() != change.seq() || (copy && !stored.userId().equals(change.enteredBy()))
                    || (!copy && !stored.payloadHash().equals(hash))) {
                return refusedWithoutRecord(change, CODE_KEY_REUSED);
            }
            boolean hideRecord = (copy || !held.isEmpty()) && !stored.userId().equals(principal.userId());
            return new Settled(new Result(change.seq(), Status.valueOf(stored.status()), stored.code(),
                hideRecord ? null : stored.entityId(), true), false);
        }
        if (copy) {
            // A copy never stops the batch: whatever needs this change is refused as a gap by its own number.
            Optional<Settled> stored = stored(held, change, copyHash);
            return stored.isPresent() ? stored.get() : hold(principal, ip, deviceId, change, held, copyHash, false);
        }
        if (refusedByReview(deviceId, change, held)) {
            return refusedByReview(change);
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
        String refusal = moduleRefusal != null ? moduleRefusal : refusal(principal, handler, eventAt, enteredAt);
        String entityId = null;
        if (refusal == null) {
            if (waitsForHeld(deviceId, change, handler)) {
                // Its handler would refuse it for good: the record it names does not exist until the held one is
                // decided.
                return waiting(principal, ip, deviceId, change, held, copyHash);
            }
            // a ChangeRejectedException rolls this transaction back
            entityId = apply(handler, principal, ip, deviceId, change, eventAt, enteredAt);
        }

        Status status = refusal == null ? Status.APPLIED : Status.REJECTED;
        String refusedNumber =
            status == Status.REJECTED ? heldTempNumber(deviceId, handler, change.payload()) : null;
        record(principal, ip, deviceId, change, eventAt, enteredAt, hash, status, refusal, entityId, refusedNumber,
            Map.of());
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

    private long lockCursor(String deviceId) {
        jdbc.update("INSERT INTO sync.device_cursor (device_id, last_seq, updated_at) VALUES (?, 0, ?) "
            + "ON CONFLICT (device_id) DO NOTHING", deviceId, utc(now()));
        return jdbc.queryForObject("SELECT last_seq FROM sync.device_cursor WHERE device_id = ? FOR UPDATE",
            Long.class, deviceId);
    }

    /** Why this user's change may not be applied, before its module is asked, or null. */
    private String refusal(AhmsPrincipal principal, SyncChangeHandler handler, Instant eventAt, Instant enteredAt) {
        if (outsideWindow(eventAt) || outsideWindow(enteredAt)) {
            // First, so no other refusal tries to store a time PostgreSQL cannot hold (only INVALID_TIME stores NULL).
            return CODE_INVALID_TIME;
        }
        if (handler == null) {
            return CODE_UNKNOWN_TYPE;
        }
        return principal.holds(handler.requiredPermission()) ? null : CODE_FORBIDDEN;
    }

    private String apply(SyncChangeHandler handler, AhmsPrincipal principal, String ip, String deviceId,
            Change change, Instant eventAt, Instant enteredAt) {
        // A temporary number this device already got a permanent number for is swapped before the module sees the
        // change (unless the handler registers the record and maps the number itself). The idempotency hash is taken
        // from the payload as sent, so a repeat still matches.
        JsonNode payload = handler.remapsTempNumbers()
            ? tempNumbers.rewrite(deviceId, change.payload()) : change.payload();
        return handler.apply(
            new ChangeContext(principal, deviceId, change.seq(), ip, payload, eventAt, enteredAt));
    }

    /**
     * Whether an administrator refused exactly this entry, so that its author's readable upload gets the same answer.
     * A refused row holding other content (a forged one) does not count, nor does a refusal while another copy of the
     * same entry still waits: one held before the refusal, as {@link #hold} keeps none afterwards. Waiting content that
     * differs changes nothing: anyone can seal it.
     */
    private boolean refusedByReview(String deviceId, Change change, List<HeldChanges.Held> held) {
        return holdsEntry(held, HeldChanges.REFUSED, deviceId, change, change.type(), change.payload())
            && !holdsEntry(held, HeldChanges.OPEN, deviceId, change, change.type(), change.payload());
    }

    /** Whether one of the author's rows for this number, in this status, holds this type and payload. */
    private boolean holdsEntry(List<HeldChanges.Held> held, String status, String deviceId, Change change,
            String type, JsonNode payload) {
        SealedCopy.Binding binding =
            new SealedCopy.Binding(deviceId, change.seq(), change.idempotencyKey(), change.enteredBy());
        JsonNode wanted = tempNumbers.rewrite(deviceId, payload);
        return held.stream()
            .filter(h -> status.equals(h.status()) && h.seq() == change.seq()
                && h.authorId().equals(change.enteredBy()))
            .flatMap(h -> heldChanges.open(h.sealed(), binding).stream())
            .anyMatch(entry -> entry.type().equals(type)
                && tempNumbers.rewrite(deviceId, entry.payload()).equals(wanted));
    }

    /** No idempotency row: a refused number stays out of the series, and the answer comes from the held row. */
    private static Settled refusedByReview(Change change) {
        return new Settled(new Result(change.seq(), Status.REJECTED, CODE_REFUSED_BY_REVIEW, null, true), false);
    }

    /**
     * Applies a held change as its author, or settles it as the clash its module found. Anything else that keeps it from
     * being applied leaves the row open and is answered with its code.
     */
    HeldDecision approve(HeldChanges.Row row, String approverId, String approverIp) {
        Approval approval;
        try {
            approval = tx.execute(s -> decide(row, approverId, approverIp, null, null));
        } catch (ChangeRejectedException | InvalidInputException | AccessDeniedException e) {
            String code = refusalCode(e);
            if (!(e instanceof SyncConflictException found)) {
                return HeldDecision.open(row.id(), code);
            }
            approval = tx.execute(s -> decide(row, approverId, approverIp, code, found.draft()));
        }
        HeldDecision decision = approval.decision();
        if (approval.applied() != null && decision.code() == null) {
            runPostUploadChecks(row.authorId(), row.deviceId(), approval.applied(), decision.entityId());
        }
        return decision;
    }

    /** Refuses a held change for good. Its copy is kept; nothing enters the author's series. */
    HeldDecision refuse(HeldChanges.Row row, String reviewerId, String reviewerIp) {
        return tx.execute(s -> {
            lockCursor(row.deviceId());
            requireOpen(row.id());
            heldChanges.settleByReview(row.id(), HeldChanges.REFUSED, reviewerId, utc(now()), CODE_REFUSED_BY_REVIEW,
                null);
            audit.record(new AuditEvent(reviewerId, null, reviewerIp, HELD_REFUSED_AUDIT, HELD_ENTITY,
                String.valueOf(row.id()), null, null, heldDetails(row)));
            return new HeldDecision(row.id(), HeldChanges.REFUSED, null, null);
        });
    }

    /** Call with the cursor locked, so the row cannot be decided or settled meanwhile. */
    private HeldChanges.Row requireOpen(long id) {
        HeldChanges.Row row = heldChanges.byId(id).orElseThrow();
        if (!HeldChanges.OPEN.equals(row.status())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
        return row;
    }

    static Map<String, String> heldDetails(HeldChanges.Row row) {
        return new HashMap<>(Map.of("changeType", row.changeType(), "seq", Long.toString(row.seq()),
            "computer", row.deviceId(), "authorId", row.authorId(), "sentBy", row.senderId()));
    }

    /**
     * One approval attempt, in one transaction under the cursor lock.
     *
     * @param moduleRefusal the clash's code when the attempt is repeated to keep a clash the module found, else null
     */
    private Approval decide(HeldChanges.Row seen, String approverId, String approverIp, String moduleRefusal,
            ConflictDraft clash) {
        String deviceId = seen.deviceId();
        lockCursor(deviceId);
        HeldChanges.Row row = requireOpen(seen.id());
        boolean keyUsed = jdbc.queryForObject(
            "SELECT EXISTS (SELECT 1 FROM sync.idempotency WHERE device_id = ? AND idempotency_key = ?)",
            Boolean.class, deviceId, row.idempotencyKey());
        if (keyUsed) {
            return Approval.open(row, CODE_KEY_REUSED);
        }
        if (isSettled(deviceId, row.seq())) {
            return Approval.open(row, CODE_SEQUENCE_USED);
        }
        HeldCopy entry = heldChanges.open(row.sealed(), row.binding()).orElse(null);
        if (entry == null) {
            return Approval.open(row, CODE_CANNOT_OPEN);
        }
        // The author's rights as they are now, whatever their account's status; never the approver's.
        Long account = UserIds.accountNumber(row.authorId());
        AhmsPrincipal author = account == null ? null : principals.loadAnyStatus(account).orElse(null);
        if (author == null) {
            return Approval.open(row, CODE_AUTHOR_UNKNOWN);
        }
        Change change = new Change(row.seq(), row.idempotencyKey(), entry.type(), entry.eventAt(), entry.enteredAt(),
            entry.payload(), row.authorId(), entry.previousSeq(), null);
        SyncChangeHandler handler = handlers.get(change.type());
        Instant eventAt = parseTime(change.eventAt());
        Instant enteredAt = parseTime(change.enteredAt());
        String entityId = null;
        if (moduleRefusal == null) {
            String refusal = refusal(author, handler, eventAt, enteredAt);
            if (refusal == null && waitsForHeld(deviceId, change, handler)) {
                refusal = CODE_WAITS_FOR_EARLIER;
            }
            if (refusal != null) {
                return Approval.open(row, refusal);
            }
            entityId = apply(handler, author, null, deviceId, change, eventAt, enteredAt);
        }

        Status status = moduleRefusal == null ? Status.APPLIED : Status.REJECTED;
        record(author, null, deviceId, change, eventAt, enteredAt, sha256(change.payload().toString()), status,
            moduleRefusal, entityId, null, Map.of("sentBy", row.senderId(), "approvedBy", approverId));
        heldChanges.settleByReview(row.id(), HeldChanges.APPROVED, approverId, utc(now()), moduleRefusal, entityId);
        if (clash != null) {
            conflicts.record(clash, author.userId(), deviceId, null, change.idempotencyKey(), change.type(), eventAt);
        }
        Map<String, String> details = heldDetails(row);
        if (entityId != null) {
            details.put("recordId", entityId);
        }
        if (moduleRefusal != null) {
            details.put("code", moduleRefusal);
        }
        audit.record(new AuditEvent(approverId, null, approverIp, HELD_APPROVED_AUDIT, HELD_ENTITY,
            String.valueOf(row.id()), null, null, details));
        return new Approval(new HeldDecision(row.id(), HeldChanges.APPROVED, moduleRefusal, entityId), change);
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
        Optional<Settled> stored = stored(held, change, copyHash);
        Settled kept = stored.isPresent() ? stored.get() : hold(principal, ip, deviceId, change, held, copyHash, true);
        return new Settled(kept.result(), true);
    }

    /**
     * Whether this very copy has its own answer even though its key may be settled: it was refused, or it still waits
     * although another copy under the key was approved. The computer must not take the approval for its own.
     */
    private static boolean answersForItself(List<HeldChanges.Held> held, Change change, String copyHash) {
        boolean approved = held.stream().anyMatch(h -> HeldChanges.APPROVED.equals(h.status()));
        return held.stream().anyMatch(h -> h.copyHash().equals(copyHash) && h.seq() == change.seq()
            && h.authorId().equals(change.enteredBy())
            && (HeldChanges.REFUSED.equals(h.status()) || approved && HeldChanges.OPEN.equals(h.status())));
    }

    /** The answer for a copy already kept: exactly this one, for this number and author. */
    private static Optional<Settled> stored(List<HeldChanges.Held> held, Change change, String copyHash) {
        return held.stream()
            .filter(h -> h.copyHash().equals(copyHash) && h.seq() == change.seq()
                && h.authorId().equals(change.enteredBy()))
            .findFirst()
            .map(h -> HeldChanges.REFUSED.equals(h.status()) ? refusedByReview(change) : heldAnswer(change, true));
    }

    /**
     * Keeps the sealed copy for review. What is stored about it is read from the opened copy, never from the request.
     *
     * @param inOrder whether the change was already found in order; else the number in the copy is checked
     */
    private Settled hold(AhmsPrincipal principal, String ip, String deviceId, Change change,
            List<HeldChanges.Held> held, String copyHash, boolean inOrder) {
        HeldCopy entry = heldChanges.open(change.sealed(), new SealedCopy.Binding(deviceId, change.seq(),
            change.idempotencyKey(), change.enteredBy())).orElse(null);
        if (entry == null) {
            return new Settled(new Result(change.seq(), Status.NOT_PROCESSED, CODE_CANNOT_OPEN, null, false), false);
        }
        // A refusal sticks: the same entry sealed again is not kept, so it can neither lift the refusal nor be
        // approved. A readable change gets here only while an earlier copy still waits, so it goes on waiting.
        if (holdsEntry(held, HeldChanges.REFUSED, deviceId, change, entry.type(), entry.payload())) {
            return inOrder
                ? new Settled(new Result(change.seq(), Status.NOT_PROCESSED, CODE_WAITS_FOR_HELD, null, false), true)
                : refusedByReview(change);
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
        // One series per author, so a colleague's waiting change holds up nobody. What a reviewer approved is left out:
        // otherwise approving out of order would make the author's lower, still unsent entries "already used", and an
        // approved forged entry with a high number would block them.
        long settled = jdbc.queryForObject(
            "SELECT coalesce(max(i.seq), 0) FROM sync.idempotency i WHERE i.device_id = ? AND i.user_id = ? "
                + "AND NOT EXISTS (SELECT 1 FROM sync.held_change h WHERE h.device_id = i.device_id "
                + "AND h.seq = i.seq AND h.idempotency_key = i.idempotency_key AND h.status = 'APPROVED')",
            Long.class, deviceId, userId);
        // A held or decided number after it lets the series continue; it never moves the series by itself.
        if (previousSeq > settled && !heldChanges.letsContinue(deviceId, userId, previousSeq)) {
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

    /** After an applied change committed (not a repeat of a settled one): never fails the upload or approval. */
    private void runPostUploadChecks(String userId, String deviceId, Change change, String entityId) {
        PostUploadCheck.AppliedChange applied =
            new PostUploadCheck.AppliedChange(deviceId, change.type(), entityId, userId);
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
            Instant enteredAt, String hash, Status status, String code, String entityId, String tempNumber,
            Map<String, String> reviewDetails) {
        Instant received = now();
        jdbc.update("INSERT INTO sync.idempotency (device_id, idempotency_key, seq, change_type, payload_hash, "
            + "status, result_code, entity_id, event_at, entered_at, received_at, user_id, temp_number) "
            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            deviceId, change.idempotencyKey(), change.seq(), change.type(), hash, status.name(), code, entityId,
            storableTime(code, eventAt), storableTime(code, enteredAt), utc(received),
            principal.userId(), tempNumber);
        jdbc.update("UPDATE sync.device_cursor SET last_seq = ?, updated_at = ? WHERE device_id = ?",
            unbrokenUpTo(deviceId), utc(received), deviceId);

        Map<String, String> details = new HashMap<>(reviewDetails);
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

    /**
     * A time as sent (its JSON when it is not text), cut so an oversized value cannot bloat the audit row. A NUL is
     * replaced: the row could never be changed, and its details could not be queried.
     */
    static String auditText(JsonNode node) {
        String text = node.isString() ? node.asString() : node.toString();
        return (text.length() > MAX_TEXT ? text.substring(0, MAX_TEXT) : text).replace('\u0000', '\uFFFD');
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

    /** {@code applied} is the change that was settled, null when the row stays open. */
    private record Approval(HeldDecision decision, Change applied) {

        static Approval open(HeldChanges.Row row, String code) {
            return new Approval(HeldDecision.open(row.id(), code), null);
        }
    }
}
