package com.zettab.ahms.patient;

import com.zettab.ahms.shared.error.FieldIssue;
import java.time.LocalDate;
import java.time.Period;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * The registration rules (spec "Validation rules"), shared by the online endpoints and the offline sync handler. It
 * has no database: the settings arrive as {@link RegistrationRules} and the lookup codes through {@link RefCodes}.
 * An empty result means the request is valid. Issues name the JSON path and a constraint code, never the value.
 */
final class PatientRegistrationValidator {

    // Input-size bounds, not business rules. They match the V010 column lengths (200, 20, 254) and the text limits.
    private static final int NAME_MAX = 200;
    private static final int NIC_MAX = 20;
    private static final int EMAIL_MAX = 254;
    private static final int ADDRESS_MAX = 500;
    private static final int REACTION_MAX = 500;
    /** Input sanity bound for an age in years. */
    static final int MAX_AGE_YEARS = 150;
    private static final Pattern EMAIL_SHAPE = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final Pattern DIGITS = Pattern.compile("[0-9]+");

    private static final String GENDER = "gender";
    private static final String TITLE = "title";
    private static final String REFERRAL_SOURCE = "referral_source";
    private static final String CITY = "city";
    private static final String RELATIONSHIP = "relationship";
    private static final String ALLERGY_TYPE = "allergy_type";
    private static final String ALLERGY_SEVERITY = "allergy_severity";

    private final List<FieldIssue> issues = new ArrayList<>();
    private final RegistrationRules rules;
    private final RefCodes codes;
    private final LocalDate today;

    private PatientRegistrationValidator(RegistrationRules rules, RefCodes codes, LocalDate today) {
        this.rules = rules;
        this.codes = codes;
        this.today = today;
    }

    static List<FieldIssue> validate(RegisterPatientRequest r, RegistrationRules rules, RefCodes codes,
            LocalDate today) {
        PatientRegistrationValidator v = new PatientRegistrationValidator(rules, codes, today);
        v.common(r.titleCode(), r.firstName(), r.lastName(), r.sexCode(), r.dateOfBirth(), r.ageYears(),
            r.mobile(), r.language(), r.patientType(), r.privacyNotice());
        v.optionalText("nic", r.nic(), NIC_MAX);
        v.optionalCode("referredByCode", r.referredByCode(), REFERRAL_SOURCE);
        v.optionalPhone("otherPhone", r.otherPhone());
        v.email(r.email());
        v.addressAndCity(r.address(), r.cityCode());
        v.emergencyContact(r.emergencyContact());
        v.allergies(r.allergyStatus(), r.allergies());
        return List.copyOf(v.issues);
    }

    static List<FieldIssue> validateQuick(QuickRegisterPatientRequest r, RegistrationRules rules, RefCodes codes,
            LocalDate today) {
        PatientRegistrationValidator v = new PatientRegistrationValidator(rules, codes, today);
        v.common(r.titleCode(), r.firstName(), r.lastName(), r.sexCode(), r.dateOfBirth(), r.ageYears(),
            r.mobile(), r.language(), r.patientType(), r.privacyNotice());
        return List.copyOf(v.issues);
    }

    /** The edit rules (AHMS-60): the same checks as registration for the fields reception may change. */
    static List<FieldIssue> validateUpdate(PatientUpdateRequest r, RegistrationRules rules, RefCodes codes) {
        PatientRegistrationValidator v = new PatientRegistrationValidator(rules, codes, null);
        if (r.version() == null) {
            v.issues.add(FieldIssue.of("version", "NotNull"));
        }
        if (v.required("mobile", r.mobile(), null)) {
            v.phone("mobile", r.mobile());
        }
        v.oneOf("patientType", r.patientType(), PatientType.class);
        v.email(blankToNull(r.email()));
        v.optionalText("address", r.address(), ADDRESS_MAX);
        v.optionalCode("cityCode", r.cityCode(), CITY);
        if (r.emergencyContact() != null) {
            v.emergencyContact(r.emergencyContact());
        }
        return List.copyOf(v.issues);
    }

    /** One allergy added after registration. */
    static List<FieldIssue> validateAllergy(AllergyInput allergy, RegistrationRules rules, RefCodes codes) {
        PatientRegistrationValidator v = new PatientRegistrationValidator(rules, codes, null);
        v.allergy("allergy", allergy);
        return v.issues.stream()
            .map(i -> new FieldIssue(i.field().replace("allergy.", ""), i.messageKey())).toList();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    /** The given date of birth, or the registration date minus the age. The caller has already validated them. */
    static LocalDate dateOfBirth(LocalDate dateOfBirth, Integer ageYears, LocalDate today) {
        return dateOfBirth != null ? dateOfBirth : today.minusYears(ageYears);
    }

    private void common(String titleCode, String firstName, String lastName, String sexCode, LocalDate dateOfBirth,
            Integer ageYears, String mobile, String language, String patientType, PrivacyNoticeInput notice) {
        optionalCode("titleCode", titleCode, TITLE);
        required("firstName", firstName, NAME_MAX);
        if (lastName != null) {
            required("lastName", lastName, NAME_MAX);
        }
        if (required("sexCode", sexCode, null)) {
            code("sexCode", sexCode, GENDER);
        }
        Integer age = dateOfBirthOrAge(dateOfBirth, ageYears);
        if (required("mobile", mobile, null)) {
            phone("mobile", mobile);
        }
        oneOf("language", language, PatientLanguage.class);
        oneOf("patientType", patientType, PatientType.class);
        privacyNotice(notice, age);
    }

    /** Checks the date of birth or age pair and returns the age in whole years, or null when it cannot be known. */
    private Integer dateOfBirthOrAge(LocalDate dateOfBirth, Integer ageYears) {
        if (dateOfBirth == null && ageYears == null) {
            issues.add(FieldIssue.of("dateOfBirth", "NotNull"));
            return null;
        }
        if (dateOfBirth != null && ageYears != null) {
            issues.add(FieldIssue.of("ageYears", "OnlyOne"));
        }
        if (dateOfBirth != null) {
            if (dateOfBirth.isAfter(today)) {
                issues.add(FieldIssue.of("dateOfBirth", "PastOrPresent"));
                return null;
            }
            int years = Period.between(dateOfBirth, today).getYears();
            if (years > MAX_AGE_YEARS) {
                // Also keeps the date inside PostgreSQL's date range.
                issues.add(FieldIssue.of("dateOfBirth", "Range"));
                return null;
            }
            return years;
        }
        if (ageYears < 0 || ageYears > MAX_AGE_YEARS) {
            issues.add(FieldIssue.of("ageYears", "Range"));
            return null;
        }
        return Period.between(dateOfBirth(null, ageYears, today), today).getYears();
    }

    private void privacyNotice(PrivacyNoticeInput notice, Integer age) {
        if (notice == null) {
            issues.add(FieldIssue.of("privacyNotice", "NotNull"));
            return;
        }
        if (!Boolean.TRUE.equals(notice.signed())) {
            issues.add(FieldIssue.of("privacyNotice.signed", "AssertTrue"));
        }
        String signedBy = notice.signedBy();
        if (signedBy == null || signedBy.isBlank()) {
            issues.add(FieldIssue.of("privacyNotice.signedBy", "NotNull"));
            return;
        }
        if (!isValue(ConsentSigner.class, signedBy)) {
            issues.add(FieldIssue.of("privacyNotice.signedBy", "Pattern"));
            return;
        }
        boolean guardian = ConsentSigner.GUARDIAN.name().equals(signedBy);
        if (!ConsentSigner.PATIENT.name().equals(signedBy)) {
            required("privacyNotice.guardianName", notice.guardianName(), NAME_MAX);
            String relationship = notice.guardianRelationshipCode();
            if (required("privacyNotice.guardianRelationshipCode", relationship, null)) {
                code("privacyNotice.guardianRelationshipCode", relationship, RELATIONSHIP);
            }
        } else {
            optionalText("privacyNotice.guardianName", notice.guardianName(), NAME_MAX);
        }
        if (age != null && age < rules.adultAgeYears() && !guardian) {
            issues.add(FieldIssue.of("privacyNotice.signedBy", "GuardianRequired"));
        }
    }

    private void addressAndCity(String address, String cityCode) {
        boolean noAddress = address == null || address.isBlank();
        boolean noCity = cityCode == null || cityCode.isBlank();
        if (noAddress && noCity) {
            issues.add(FieldIssue.of("address", "NotBlank"));
        } else if (!noAddress) {
            optionalText("address", address, ADDRESS_MAX);
        }
        optionalCode("cityCode", cityCode, CITY);
    }

    private void emergencyContact(EmergencyContactInput contact) {
        if (contact == null) {
            issues.add(FieldIssue.of("emergencyContact", "NotNull"));
            return;
        }
        required("emergencyContact.name", contact.name(), NAME_MAX);
        if (required("emergencyContact.relationshipCode", contact.relationshipCode(), null)) {
            code("emergencyContact.relationshipCode", contact.relationshipCode(), RELATIONSHIP);
        }
        if (required("emergencyContact.phone", contact.phone(), null)) {
            phone("emergencyContact.phone", contact.phone());
        }
    }

    private void allergies(String status, List<AllergyInput> allergies) {
        if (status == null || status.isBlank()) {
            issues.add(FieldIssue.of("allergyStatus", "NotNull"));
            return;
        }
        boolean none = AllergyStatus.NONE_KNOWN.name().equals(status);
        boolean recorded = AllergyStatus.RECORDED.name().equals(status);
        if (!none && !recorded) {
            issues.add(FieldIssue.of("allergyStatus", "Pattern"));
            return;
        }
        boolean empty = allergies == null || allergies.isEmpty();
        if (none && !empty) {
            issues.add(FieldIssue.of("allergies", "Size"));
        }
        if (recorded && empty) {
            issues.add(FieldIssue.of("allergies", "NotEmpty"));
        }
        if (empty) {
            return;
        }
        for (int i = 0; i < allergies.size(); i++) {
            allergy("allergies[" + i + "]", allergies.get(i));
        }
    }

    private void allergy(String path, AllergyInput a) {
        if (a == null) {
            issues.add(FieldIssue.of(path, "NotNull"));
            return;
        }
        required(path + ".substance", a.substance(), NAME_MAX);
        optionalCode(path + ".allergyTypeCode", a.allergyTypeCode(), ALLERGY_TYPE);
        optionalCode(path + ".severityCode", a.severityCode(), ALLERGY_SEVERITY);
        optionalText(path + ".reaction", a.reaction(), REACTION_MAX);
    }

    private void email(String email) {
        if (email == null) {
            return;
        }
        if (email.length() > EMAIL_MAX) {
            issues.add(FieldIssue.of("email", "Size"));
        } else if (hasNul(email)) {
            issues.add(FieldIssue.of("email", "Pattern"));
        } else if (!EMAIL_SHAPE.matcher(email).matches()) {
            issues.add(FieldIssue.of("email", "Email"));
        }
    }

    /** Required text: null is NotNull, blank is NotBlank, over {@code max} (when given) is Size. True when usable. */
    private boolean required(String field, String value, Integer max) {
        if (value == null) {
            issues.add(FieldIssue.of(field, "NotNull"));
            return false;
        }
        if (value.isBlank()) {
            issues.add(FieldIssue.of(field, "NotBlank"));
            return false;
        }
        if (max != null && value.length() > max) {
            issues.add(FieldIssue.of(field, "Size"));
            return false;
        }
        if (hasNul(value)) {
            issues.add(FieldIssue.of(field, "Pattern"));
            return false;
        }
        return true;
    }

    private void optionalText(String field, String value, int max) {
        if (value == null) {
            return;
        }
        if (value.length() > max) {
            issues.add(FieldIssue.of(field, "Size"));
        } else if (hasNul(value)) {
            issues.add(FieldIssue.of(field, "Pattern"));
        }
    }

    /** PostgreSQL text cannot hold a NUL character, so it is refused here instead of failing in the database. */
    private static boolean hasNul(String value) {
        return value.indexOf('\u0000') >= 0;
    }

    private void optionalCode(String field, String value, String listKey) {
        if (value != null && !value.isBlank()) {
            code(field, value, listKey);
        }
    }

    private void code(String field, String value, String listKey) {
        if (!codes.isActive(listKey, value)) {
            issues.add(FieldIssue.of(field, "UnknownCode"));
        }
    }

    private void optionalPhone(String field, String value) {
        if (value != null) {
            phone(field, value);
        }
    }

    private void phone(String field, String value) {
        if (value.length() != rules.phoneDigits() || !DIGITS.matcher(value).matches()) {
            issues.add(FieldIssue.of(field, "PhoneDigits"));
        }
    }

    private <E extends Enum<E>> void oneOf(String field, String value, Class<E> type) {
        if (value == null || value.isBlank()) {
            issues.add(FieldIssue.of(field, "NotNull"));
        } else if (!isValue(type, value)) {
            issues.add(FieldIssue.of(field, "Pattern"));
        }
    }

    private static <E extends Enum<E>> boolean isValue(Class<E> type, String value) {
        for (E constant : type.getEnumConstants()) {
            if (constant.name().equals(value)) {
                return true;
            }
        }
        return false;
    }
}
