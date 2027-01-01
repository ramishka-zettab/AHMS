package com.zettab.ahms.treatment;

import com.zettab.ahms.billing.PayerType;

/**
 * One package for one patient, sold at a visit or an admission: exactly one of the two is given.
 *
 * @param payerType  as recorded on that visit or admission
 * @param requestKey the same on every retry of this sale, and unique across all sales
 */
public record PackageSale(long patientId, Long visitId, Long admissionId, PayerType payerType, long packageId,
        String requestKey, String userId) {
}
