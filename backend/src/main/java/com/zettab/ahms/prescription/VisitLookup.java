package com.zettab.ahms.prescription;

import java.time.LocalDate;
import java.util.List;

/** One patient found by their exact number, with their latest visits. */
public record VisitLookup(String pid, String patientName, List<Visit> visits) {

    public record Visit(long visitId, String visitNo, LocalDate date, long doctorId) {
    }
}
