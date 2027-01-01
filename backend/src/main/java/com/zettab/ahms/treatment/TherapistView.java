package com.zettab.ahms.treatment;

/** A therapist's profile with the account's display name. */
public record TherapistView(long id, long userId, String name, String genderCode, boolean active, long version) {
}
