package com.zettab.ahms.billing;

/**
 * Which kinds of charge a non-paying patient still pays for. Q10 and Q28 (standard defaults, not yet approved by
 * the hospital): consultation, bed and doctor are free; medicines and therapies are free unless an admin setting
 * says otherwise. {@code SettingsNonPayingChargePolicy} reads those settings.
 */
public interface NonPayingChargePolicy {

    boolean isChargeable(ChargeKind kind);
}
