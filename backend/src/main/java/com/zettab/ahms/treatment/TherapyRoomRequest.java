package com.zettab.ahms.treatment;


import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * @param roomType an item of the {@code therapy_room_type} list
 * @param version  the one the room was read with; required when changing, ignored when creating
 */
public record TherapyRoomRequest(@NotBlank @Size(max = 100) @Pattern(regexp = "[^\\x00]*") String name,
        @NotBlank @Size(max = 49) String roomType, @NotNull Boolean active, Long version) {

    public TherapyRoomRequest {
        // Before validation: @NotBlank alone lets a name of Unicode spaces through, which would be stored empty.
        name = name == null ? null : name.strip();
    }
}
