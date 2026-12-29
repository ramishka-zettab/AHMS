package com.zettab.ahms.opd;

/** A doctor's profile with the account's display name. */
public record DoctorProfileView(long id, long userId, String name, String registrationNumber, String title,
        String room, String genderCode, boolean active,
        long version) {
}
