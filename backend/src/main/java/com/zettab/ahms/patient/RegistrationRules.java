package com.zettab.ahms.patient;

import java.util.Map;

/**
 * The registration rules an admin may change, as stored in {@code patient.registration_rule}. Nothing here has a
 * default: a missing row is a configuration error, not a reason to guess.
 */
public record RegistrationRules(int phoneDigits, int adultAgeYears) {

    static final String PHONE_DIGITS = "PHONE_DIGITS";
    static final String ADULT_AGE_YEARS = "ADULT_AGE_YEARS";

    public static RegistrationRules from(Map<String, Integer> values) {
        return new RegistrationRules(get(values, PHONE_DIGITS), get(values, ADULT_AGE_YEARS));
    }

    private static int get(Map<String, Integer> values, String key) {
        Integer value = values.get(key);
        if (value == null) {
            throw new IllegalStateException("patient.registration_rule has no row for " + key);
        }
        return value;
    }
}
