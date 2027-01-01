package com.zettab.ahms.ipd;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** A room of a ward. It has no rate: room rates are on the price list (AHMS-86). */
public record RoomRequest(@NotBlank @Size(max = 20) @Pattern(regexp = "[^\\x00]*") String roomNo,
        @NotNull Boolean airConditioned, @NotNull Boolean active, Long version) {

    public RoomRequest {
        roomNo = roomNo == null ? null : roomNo.strip();
    }
}
