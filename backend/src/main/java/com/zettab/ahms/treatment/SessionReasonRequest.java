package com.zettab.ahms.treatment;


import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** @param reasonCode an item of the reason list that belongs to the action */
public record SessionReasonRequest(@NotBlank @Size(max = 49) String reasonCode) {
}
