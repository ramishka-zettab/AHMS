package com.zettab.ahms.treatment;

import com.zettab.ahms.billing.PayerType;
import java.util.List;

/**
 * What can be sold to one patient now.
 *
 * @param visits       today's visits; none means the patient must be checked in first
 * @param validityDays how long a package sold today can be used; null until an admin sets it, and nothing is sold
 */
public record SaleOffer(String pid, String patientName, List<Visit> visits, List<PackageView> packages,
        Integer validityDays) {

    public record Visit(long visitId, String visitNo, PayerType visitType) {
    }
}
