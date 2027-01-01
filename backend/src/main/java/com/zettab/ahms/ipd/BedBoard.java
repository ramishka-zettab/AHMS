package com.zettab.ahms.ipd;

import com.zettab.ahms.billing.PayerType;
import java.util.List;

/**
 * The beds in use, by ward (AHMS-79).
 *
 * @param patients  false when the user may see only which beds are available
 * @param canChange whether the user may reserve, block and free beds
 */
public record BedBoard(boolean patients, boolean canChange, List<Ward> wards) {

    public record Ward(String code, String name, PayerType wardType, String sexCode, List<Bed> beds) {
    }

    /** @param reason why it is reserved or blocked; only with {@code patients} */
    public record Bed(long id, String roomNo, boolean airConditioned, String bedNo, BedState state, String reason,
            Patient patient) {
    }

    /**
     * @param day  the day of the stay, 1 on the day of admission
     * @param days the days until the expected discharge, null while none is expected
     */
    public record Patient(String pid, String name, long day, Long days) {
    }
}
