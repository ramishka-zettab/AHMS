package com.zettab.ahms.billing;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * What a module sends to {@link ChargeService#emit}. The price is never part of it: billing looks it up.
 *
 * @param patientId      the patient (required)
 * @param visitId        the OPD visit, or null
 * @param admissionId    the admission, or null
 * @param payerType      paying or non-paying, as recorded on the visit or admission (required)
 * @param sourceModule   the module that sends the charge, e.g. {@code pharmacy} (required)
 * @param sourceId       the record in that module the charge comes from, e.g. a dispense id (required)
 * @param idempotencyKey a key that is the same on every retry of this charge and unique across all charges (required)
 * @param kind           what the charge is for (required)
 * @param description    the line text shown on the bill (required)
 * @param qty            quantity, more than 0, at most 3 decimals (required)
 * @param priceItemId    the price-list item (required)
 * @param serviceDate    the date the price is looked up for (required)
 * @param extra          true when the charge is outside a package or the standard visit fee
 * @param createdBy      who sends it (required)
 */
public record ChargeRequest(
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
    long priceItemId,
    LocalDate serviceDate,
    boolean extra,
    String createdBy) {
}
