package com.zettab.ahms.pharmacy;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;

/** The bodies of the transfer endpoints. Quantities are in {@code unitCode}, any unit of the item. */
public final class TransferRequests {

    /** PostgreSQL cannot store a NUL character. */
    private static final String STORABLE = "[^\\x00]*";

    private TransferRequests() {
    }

    /** @param requestKey chosen by the client; sending the same request again adds nothing */
    public record Create(@NotBlank @Size(max = 100) @Pattern(regexp = STORABLE) String requestKey, @NotBlank String fromLocation,
                         @NotBlank String toLocation, @NotEmpty @Size(max = 100) List<@NotNull @Valid Wanted> lines) {
    }

    public record Wanted(@NotNull Long itemId, @NotNull BigDecimal qty, @NotBlank @Pattern(regexp = STORABLE) String unitCode) {
    }

    /** @param lines every line of the transfer once; 0 sends none of it */
    public record Issue(@NotNull Long lockVersion, @NotEmpty List<@NotNull @Valid Sent> lines) {
    }

    public record Sent(@NotNull Long lineId, @NotNull BigDecimal qty, @NotBlank @Pattern(regexp = STORABLE) String unitCode) {
    }

    /** @param lots every issued lot once */
    public record Receive(@NotNull Long lockVersion, @NotEmpty List<@NotNull @Valid Arrived> lots) {
    }

    /** @param qtyDamaged the part of {@code qtyReceived} that is damaged */
    public record Arrived(@NotNull Long lineId, @NotNull Long lotId, @NotNull BigDecimal qtyReceived,
                          @NotNull BigDecimal qtyDamaged, @NotBlank @Pattern(regexp = STORABLE) String unitCode) {
    }

    public record Reject(@NotNull Long lockVersion, @NotBlank @Size(max = 500) @Pattern(regexp = STORABLE) String reason) {
    }

    public record Cancel(@NotNull Long lockVersion) {
    }
}
