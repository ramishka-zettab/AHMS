package com.zettab.ahms.prescription;

import com.zettab.ahms.pharmacy.catalogue.PrescribableItem;
import java.time.LocalDate;
import java.util.List;

/**
 * What the entry screen needs for today, also kept on a computer for offline entry. No price, cost or billing state.
 *
 * @param paperNos the paper numbers entered today, to warn about one typed twice while offline
 */
public record EntryData(LocalDate date, List<Visit> visits, List<Doctor> doctors, List<PrescribableItem> medicines,
        List<String> paperNos) {

    public record Visit(long visitId, String visitNo, String tokenNo, String pid, String patientName, long doctorId) {
    }

    public record Doctor(long doctorId, String name, String title) {
    }
}
