package com.zettab.ahms.ipd;

import com.zettab.ahms.billing.PayerType;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * The beds in use, by ward (AHMS-79).
 *
 * @param patients  false when the user may see only which beds are available
 * @param canChange whether the user may reserve, block and free beds
 * @param asOf      when it was so, for a computer that shows it later without a connection
 */
public record BedBoard(boolean patients, boolean canChange, Instant asOf, List<Ward> wards) {

    public record Ward(String code, String name, PayerType wardType, String sexCode, List<Bed> beds) {
    }

    /**
     * @param reason why it is reserved or blocked; only with {@code patients}
     * @param mark   names this state; a change of the bed says it
     */
    public record Bed(long id, String roomNo, boolean airConditioned, String bedNo, BedState state, String reason,
            UUID mark, Patient patient) {
    }

    /**
     * @param day  the day of the stay, 1 on the day of admission
     * @param days the days until the expected discharge, null while none is expected
     */
    public record Patient(String pid, String name, long day, Long days) {
    }
}
