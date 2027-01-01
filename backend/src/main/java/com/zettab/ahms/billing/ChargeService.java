package com.zettab.ahms.billing;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import com.zettab.ahms.shared.money.Money;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The one way a module sends a charge to billing. Idempotent and source-linked: see docs/modules/M12-billing.md.
 * Both methods join the caller's transaction, so a charge commits or rolls back with the action that caused it.
 */
@Service
public class ChargeService {

    private static final int QTY_MAX_SCALE = 3;
    private static final int QTY_MAX_PRECISION = 12;
    private static final int TEXT_MAX = 100;
    private static final int DESCRIPTION_MAX = 500;
    /** Reversal rows use keys that start with this, so emit refuses it: the two can never clash. */
    static final String REVERSAL_KEY_PREFIX = "reversal-of-";
    private static final String REVERSAL_DESCRIPTION_PREFIX = "Reversal: ";
    private static final String COLUMNS = "id, patient_id, visit_id, admission_id, payer_type, source_module, "
        + "source_id, idempotency_key, kind, description, qty, unit_price, amount, price_item_id, extra, status, "
        + "invoice_id, reverses_charge_id, reversal_reason, created_by, created_at";

    private static final RowMapper<Charge> MAPPER = ChargeService::map;

    private final JdbcTemplate jdbc;
    private final PriceLookup prices;
    private final MedicinePriceLookup medicines;
    private final NonPayingChargePolicy nonPaying;
    private final AuditService audit;

    ChargeService(JdbcTemplate jdbc, PriceLookup prices, MedicinePriceLookup medicines, NonPayingChargePolicy nonPaying,
            AuditService audit) {
        this.jdbc = jdbc;
        this.prices = prices;
        this.medicines = medicines;
        this.nonPaying = nonPaying;
        this.audit = audit;
    }

    /**
     * Sends one charge. The same idempotency key from the same source with the same content returns the charge that
     * already exists, so a retry or double click never bills twice. A non-paying patient gets no charge (empty
     * result) unless the policy says that kind is chargeable.
     *
     * @throws InvalidInputException   when the request is incomplete, the quantity is not usable, or the price item
     *                                 has no price on the service date
     * @throws ChargeConflictException when the key already belongs to another source or to different content
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public Optional<Charge> emit(ChargeRequest request) {
        return emit(request, () -> prices.unitPrice(request.priceItemId(), request.serviceDate()));
    }

    /**
     * {@link #emit} for a medicine: {@code priceItemId} is the pharmacy item, {@code qty} is in its dispensing unit and
     * the price is the catalogue's selling price.
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public Optional<Charge> emitMedicine(ChargeRequest request) {
        return emit(request, () -> medicines.sellingPrice(request.priceItemId()));
    }

    /** False when {@link #emit} would answer with no charge, so a sender need not work one out. */
    public boolean isCharged(PayerType payerType, ChargeKind kind) {
        return payerType != PayerType.NON_PAYING || nonPaying.isChargeable(kind);
    }

    private Optional<Charge> emit(ChargeRequest request, Supplier<Optional<Money>> price) {
        validate(request);

        Optional<Charge> existing = findByKey(request.idempotencyKey());
        if (existing.isPresent()) {
            return Optional.of(sameAs(existing.get(), request));
        }
        if (!isCharged(request.payerType(), request.kind())) {
            return Optional.empty();
        }

        Money unitPrice = price.get()
            .orElseThrow(() -> invalid("priceItemId", "NoPrice"));
        Money amount;
        try {
            amount = Money.of(unitPrice.amount().multiply(request.qty()));
        } catch (ArithmeticException e) {
            throw invalid("qty", "NotWholeCents");
        }

        List<Charge> inserted = jdbc.query(
            "INSERT INTO billing.charge (patient_id, visit_id, admission_id, payer_type, source_module, source_id, "
                + "idempotency_key, kind, description, qty, unit_price, amount, price_item_id, extra, created_by) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                + "ON CONFLICT DO NOTHING RETURNING " + COLUMNS,
            MAPPER,
            request.patientId(), request.visitId(), request.admissionId(), request.payerType().name(),
            request.sourceModule(), request.sourceId(), request.idempotencyKey(), request.kind().name(),
            request.description(), request.qty(), unitPrice.amount(), amount.amount(), request.priceItemId(),
            request.extra(), request.createdBy());
        if (!inserted.isEmpty()) {
            return Optional.of(inserted.get(0));
        }
        // A concurrent emit with the same key committed first: answer with its row, or refuse a clash.
        Charge winner = findByKey(request.idempotencyKey())
            .orElseThrow(() -> new IllegalStateException("charge insert skipped but no row has the key"));
        return Optional.of(sameAs(winner, request));
    }

    /**
     * Reverses a charge that is not invoiced yet: adds a row with the opposite amount linked to the original and
     * marks the original REVERSED. Nothing is deleted. Reversing the same charge again returns the same reversal. A
     * charge that is already invoiced is corrected with a credit note instead (AHMS-115), so it is refused here.
     *
     * @throws ChargeNotFoundException when no charge has the id
     * @throws ChargeConflictException when the charge is invoiced or is itself a reversal
     * @throws InvalidInputException   when reason or userId is blank
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public Charge reverse(long chargeId, String reason, String userId) {
        List<String> issues = new java.util.ArrayList<>();
        requireText(reason, "reason", issues, DESCRIPTION_MAX);
        requireText(userId, "userId", issues, TEXT_MAX);
        throwIfAny(issues);

        Charge original = jdbc.query("SELECT " + COLUMNS + " FROM billing.charge WHERE id = ? FOR UPDATE", MAPPER,
            chargeId).stream().findFirst().orElseThrow(ChargeNotFoundException::new);
        if (original.reversesChargeId() != null) {
            throw new ChargeConflictException("A reversal cannot be reversed");
        }
        Optional<Charge> already = jdbc.query("SELECT " + COLUMNS + " FROM billing.charge WHERE reverses_charge_id = ?",
            MAPPER, chargeId).stream().findFirst();
        if (already.isPresent()) {
            return already.get();
        }
        if (original.status() != ChargeStatus.UNBILLED) {
            throw new ChargeConflictException("An invoiced charge is corrected with a credit note");
        }

        Charge reversal = jdbc.queryForObject(
            "INSERT INTO billing.charge (patient_id, visit_id, admission_id, payer_type, source_module, source_id, "
                + "idempotency_key, kind, description, qty, unit_price, amount, price_item_id, extra, status, "
                + "reverses_charge_id, reversal_reason, created_by) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'REVERSED', ?, ?, ?) RETURNING " + COLUMNS,
            MAPPER,
            original.patientId(), original.visitId(), original.admissionId(), original.payerType().name(),
            original.sourceModule(), original.sourceId(), REVERSAL_KEY_PREFIX + original.id(), original.kind().name(),
            reversalDescription(original.description()), original.qty(), original.unitPrice().amount(),
            original.amount().negate().amount(), original.priceItemId(), original.extra(), original.id(), reason,
            userId);
        jdbc.update("UPDATE billing.charge SET status = 'REVERSED' WHERE id = ?", original.id());

        audit.record(new AuditEvent(userId, null, null, "CHARGE_REVERSED", "charge", String.valueOf(original.id()),
            null, null, Map.of("reversalId", String.valueOf(reversal.id()), "sourceModule", original.sourceModule())));
        return reversal;
    }

    private static String reversalDescription(String original) {
        String text = REVERSAL_DESCRIPTION_PREFIX + original;
        return text.length() > DESCRIPTION_MAX ? text.substring(0, DESCRIPTION_MAX) : text;
    }

    private Optional<Charge> findByKey(String key) {
        return jdbc.query("SELECT " + COLUMNS + " FROM billing.charge WHERE idempotency_key = ?", MAPPER, key)
            .stream().findFirst();
    }

    /** The retry must be the same charge: same source and same content, else the key is being misused. */
    private static Charge sameAs(Charge stored, ChargeRequest request) {
        if (!stored.sourceModule().equals(request.sourceModule()) || !stored.sourceId().equals(request.sourceId())) {
            throw new ChargeConflictException("The idempotency key belongs to another source");
        }
        boolean same = stored.patientId() == request.patientId()
            && stored.kind() == request.kind()
            && stored.priceItemId() == request.priceItemId()
            && stored.qty().compareTo(request.qty()) == 0
            && stored.reversesChargeId() == null;
        if (!same) {
            throw new ChargeConflictException("The idempotency key was already used for a different charge");
        }
        return stored;
    }

    private static void validate(ChargeRequest r) {
        Objects.requireNonNull(r, "request");
        List<String> issues = new java.util.ArrayList<>();
        if (r.payerType() == null) {
            issues.add("payerType");
        }
        if (r.kind() == null) {
            issues.add("kind");
        }
        if (r.serviceDate() == null) {
            issues.add("serviceDate");
        }
        requireText(r.sourceModule(), "sourceModule", issues, 50);
        requireText(r.sourceId(), "sourceId", issues, TEXT_MAX);
        requireText(r.idempotencyKey(), "idempotencyKey", issues, TEXT_MAX);
        if (r.idempotencyKey() != null && r.idempotencyKey().startsWith(REVERSAL_KEY_PREFIX)) {
            issues.add("idempotencyKey");
        }
        requireText(r.description(), "description", issues, DESCRIPTION_MAX);
        requireText(r.createdBy(), "createdBy", issues, TEXT_MAX);
        BigDecimal qty = r.qty();
        if (qty == null || qty.signum() <= 0 || qty.scale() > QTY_MAX_SCALE
            || qty.precision() - qty.scale() > QTY_MAX_PRECISION - QTY_MAX_SCALE) {
            issues.add("qty");
        }
        throwIfAny(issues);
    }

    private static void requireText(String value, String name, List<String> issues, int max) {
        if (value == null || value.isBlank() || value.length() > max) {
            issues.add(name);
        }
    }

    private static void throwIfAny(List<String> fields) {
        if (!fields.isEmpty()) {
            throw new InvalidInputException(fields.stream().map(f -> FieldIssue.of(f, "Invalid")).toList());
        }
    }

    private static InvalidInputException invalid(String field, String code) {
        return new InvalidInputException(List.of(FieldIssue.of(field, code)));
    }

    private static Charge map(ResultSet rs, int row) throws SQLException {
        return new Charge(
            rs.getLong("id"), rs.getLong("patient_id"), nullableLong(rs, "visit_id"), nullableLong(rs, "admission_id"),
            PayerType.valueOf(rs.getString("payer_type")), rs.getString("source_module"), rs.getString("source_id"),
            rs.getString("idempotency_key"), ChargeKind.valueOf(rs.getString("kind")), rs.getString("description"),
            rs.getBigDecimal("qty"), Money.of(rs.getBigDecimal("unit_price")), Money.of(rs.getBigDecimal("amount")),
            rs.getLong("price_item_id"), rs.getBoolean("extra"), ChargeStatus.valueOf(rs.getString("status")),
            nullableLong(rs, "invoice_id"), nullableLong(rs, "reverses_charge_id"), rs.getString("reversal_reason"),
            rs.getString("created_by"), rs.getTimestamp("created_at").toInstant());
    }

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }
}
