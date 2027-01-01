package com.zettab.ahms.pharmacy.count;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;

/** The bodies of the stock count endpoints. */
public final class StockCountRequests {

    /** PostgreSQL cannot store a NUL character. */
    private static final String STORABLE = "[^\\x00]*";

    private StockCountRequests() {
    }

    /** @param blind the counters do not see what the system holds while the count is open */
    public record Start(@NotNull Boolean blind) {
    }

    public record Lines(@NotNull Long lockVersion,
                        @NotEmpty @Size(max = 5000) List<@NotNull @Valid Counted> lines) {
    }

    /**
     * @param qtyCounted what is on the shelf now, in {@code unitCode}; null changes only the reason, so the count and
     *                   the stock it was compared with stay as they were
     */
    public record Counted(@NotNull Long lineId, BigDecimal qtyCounted,
                          @Pattern(regexp = STORABLE) String unitCode,
                          @Size(max = 49) @Pattern(regexp = STORABLE) String reasonCode) {
    }

    public record Version(@NotNull Long lockVersion) {
    }
}
