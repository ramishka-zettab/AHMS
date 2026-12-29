package com.zettab.ahms.opd;

import java.util.List;

public record TodayVisits(Summary summary, List<VisitRow> visits) {

    /** @param notBilled completed paying visits that have not been billed */
    public record Summary(long visits, long paying, long nonPaying, long notBilled) {
    }
}
