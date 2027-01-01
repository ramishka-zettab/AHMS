package com.zettab.ahms.pharmacy.dispense;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;

/**
 * Dispenses what the counter has stock for. {@code entryKey} is made by the client, so a retry dispenses nothing twice.
 */
public record DispenseRequest(@NotNull UUID entryKey, boolean checkedWithPrescriber) {
}
