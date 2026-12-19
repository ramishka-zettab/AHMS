package com.zettab.ahms.billing;

import com.zettab.ahms.shared.money.Money;
import java.math.BigDecimal;
import java.time.Instant;

/** A stored charge. A reversal row has a negative amount and {@code reversesChargeId} set. */
public record Charge(
    long id,
    long patientId,
    Long visitId,
    Long admissionId,
    PayerType payerType,
    String sourceModule,
    String sourceId,
    String idempotencyKey,
    ChargeKind kind,
    String description,
    BigDecimal qty,
    Money unitPrice,
    Money amount,
    long priceItemId,
    boolean extra,
    ChargeStatus status,
    Long invoiceId,
    Long reversesChargeId,
    String reversalReason,
    String createdBy,
    Instant createdAt) {
}
