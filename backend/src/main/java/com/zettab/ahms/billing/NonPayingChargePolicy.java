package com.zettab.ahms.billing;

/**
 * Which kinds of charge a non-paying patient still pays for. Q10 and Q28 (standard defaults, not yet approved by
 * the hospital): consultation, bed and doctor are free; medicines and therapies are free unless an admin setting
 * says otherwise. AHMS-255 adds those settings and the real bean; until then {@link ChargeService}
 * uses a placeholder that charges nothing to a non-paying patient.
 */
public interface NonPayingChargePolicy {

    boolean isChargeable(ChargeKind kind);
}
