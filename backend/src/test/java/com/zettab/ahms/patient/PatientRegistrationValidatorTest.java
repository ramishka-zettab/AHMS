package com.zettab.ahms.patient;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.shared.error.FieldIssue;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** AHMS-49: every registration rule, with no database. The codes below are synthetic, not prototype data. */
class PatientRegistrationValidatorTest {

    private static final RegistrationRules RULES = new RegistrationRules(10, 18);
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 20);
    private static final Set<String> ACTIVE = Set.of("gender/MALE", "relationship/SPOUSE", "city/CITY_A", "title/MR",
        "referral_source/SELF", "allergy_type/TYPE_A", "allergy_severity/SEV_A");
    /** Accepts the active codes above; "city/OLD_CITY" stands for a deactivated item and is refused like any other. */
    private static final RefCodes CODES = (list, code) -> ACTIVE.contains(list + "/" + code);

    /** A mutable copy of a full request, so each test changes one field. */
    static final class Req {
        String titleCode = "MR";
        String firstName = "Test";
        String lastName = "Person";
        String sexCode = "MALE";
        LocalDate dateOfBirth = LocalDate.of(1990, 4, 1);
        Integer ageYears;
        String nic = "123456789V";
        String language = "EN";
        String patientType = "PAYING";
        String referredByCode = "SELF";
        String mobile = "0712345678";
        String otherPhone;
        String email = "a@b.lk";
        String address = "1 Test Road";
        String cityCode = "CITY_A";
        EmergencyContactInput emergencyContact = new EmergencyContactInput("Contact", "SPOUSE", "0712345679");
        String allergyStatus = "RECORDED";
        List<AllergyInput> allergies = List.of(new AllergyInput("Substance", "TYPE_A", "SEV_A", "Rash"));
        PrivacyNoticeInput privacyNotice = new PrivacyNoticeInput(true, "PATIENT", null, null, null, null, null);

        RegisterPatientRequest build() {
            return new RegisterPatientRequest(titleCode, firstName, lastName, sexCode, dateOfBirth, ageYears, nic,
                language, patientType, referredByCode, mobile, otherPhone, email, address, cityCode,
                emergencyContact, allergyStatus, allergies, privacyNotice);
        }
    }

    private static List<FieldIssue> validate(Consumer<Req> change) {
        Req r = new Req();
        change.accept(r);
        return PatientRegistrationValidator.validate(r.build(), RULES, CODES, TODAY);
    }

    private static FieldIssue issue(String field, String code) {
        return FieldIssue.of(field, code);
    }

    @Test
    void validFullRequestHasNoIssues() {
        assertThat(validate(r -> { })).isEmpty();
    }

    static Stream<Arguments> requiredFields() {
        return Stream.of(
            Arguments.of("firstName null", (Consumer<Req>) r -> r.firstName = null, "firstName"),
            Arguments.of("firstName blank", (Consumer<Req>) r -> r.firstName = "  ", "firstName"),
            Arguments.of("sexCode", (Consumer<Req>) r -> r.sexCode = null, "sexCode"),
            Arguments.of("mobile", (Consumer<Req>) r -> r.mobile = null, "mobile"),
            Arguments.of("mobile blank", (Consumer<Req>) r -> r.mobile = " ", "mobile"),
            Arguments.of("language", (Consumer<Req>) r -> r.language = null, "language"),
            Arguments.of("patientType", (Consumer<Req>) r -> r.patientType = " ", "patientType"),
            Arguments.of("emergencyContact", (Consumer<Req>) r -> r.emergencyContact = null, "emergencyContact"),
            Arguments.of("allergyStatus", (Consumer<Req>) r -> r.allergyStatus = null, "allergyStatus"),
            Arguments.of("privacyNotice", (Consumer<Req>) r -> r.privacyNotice = null, "privacyNotice"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("requiredFields")
    void eachRequiredFieldIsReported(String name, Consumer<Req> change, String field) {
        assertThat(validate(change)).extracting(FieldIssue::field).contains(field);
    }

    @Test
    void cityOrAddressIsRequired() {
        assertThat(validate(r -> { r.address = null; r.cityCode = null; }))
            .extracting(FieldIssue::field).contains("address");
        assertThat(validate(r -> { r.address = null; })).isEmpty();
        assertThat(validate(r -> { r.cityCode = null; })).isEmpty();
    }

    @Test
    void phoneMustHaveTheConfiguredDigitCount() {
        assertThat(validate(r -> r.mobile = "071234567")).contains(issue("mobile", "PhoneDigits"));
        assertThat(validate(r -> r.mobile = "07123456789")).contains(issue("mobile", "PhoneDigits"));
        assertThat(validate(r -> r.mobile = "07123A5678")).contains(issue("mobile", "PhoneDigits"));

        Req r = new Req();
        r.mobile = "071234567";
        assertThat(PatientRegistrationValidator.validate(r.build(), new RegistrationRules(9, 18), CODES, TODAY))
            .doesNotContain(issue("mobile", "PhoneDigits"));
    }

    @Test
    void otherPhoneAndEmergencyPhoneFollowTheSameRule() {
        assertThat(validate(r -> r.otherPhone = "123")).contains(issue("otherPhone", "PhoneDigits"));
        assertThat(validate(r -> r.otherPhone = "0112345678")).isEmpty();
        assertThat(validate(r -> r.emergencyContact = new EmergencyContactInput("C", "SPOUSE", "12")))
            .contains(issue("emergencyContact.phone", "PhoneDigits"));
    }

    @Test
    void exactlyOneOfDobOrAge() {
        assertThat(validate(r -> r.dateOfBirth = null)).contains(issue("dateOfBirth", "NotNull"));
        assertThat(validate(r -> r.ageYears = 30)).contains(issue("ageYears", "OnlyOne"));
        assertThat(validate(r -> { r.dateOfBirth = null; r.ageYears = 30; })).isEmpty();
    }

    @Test
    void futureDobRefused() {
        assertThat(validate(r -> r.dateOfBirth = TODAY.plusDays(1))).contains(issue("dateOfBirth", "PastOrPresent"));
    }

    @Test
    void ageOutOfRangeRefused() {
        assertThat(validate(r -> { r.dateOfBirth = null; r.ageYears = -1; })).contains(issue("ageYears", "Range"));
        assertThat(validate(r -> { r.dateOfBirth = null; r.ageYears = 151; })).contains(issue("ageYears", "Range"));
    }

    @Test
    void dobOlderThanTheMaximumAgeRefused() {
        assertThat(validate(r -> r.dateOfBirth = TODAY.minusYears(150))).isEmpty();
        assertThat(validate(r -> r.dateOfBirth = TODAY.minusYears(151))).contains(issue("dateOfBirth", "Range"));
        assertThat(validate(r -> r.dateOfBirth = LocalDate.of(-5000, 1, 1))).contains(issue("dateOfBirth", "Range"));
    }

    @Test
    void guardianNameIsBoundedForEverySigner() {
        String tooLong = "x".repeat(201);
        assertThat(validate(r -> r.privacyNotice = new PrivacyNoticeInput(true, "PATIENT", tooLong, null, null, null, null)))
            .contains(issue("privacyNotice.guardianName", "Size"));
        assertThat(validate(r -> r.privacyNotice = new PrivacyNoticeInput(true, "PATIENT", "x".repeat(200), null, null, null, null)))
            .isEmpty();
    }

    static Stream<Arguments> textFieldsWithNul() {
        String nul = "a\u0000b";
        return Stream.of(
            Arguments.of((Consumer<Req>) r -> r.firstName = nul, "firstName"),
            Arguments.of((Consumer<Req>) r -> r.lastName = nul, "lastName"),
            Arguments.of((Consumer<Req>) r -> r.nic = nul, "nic"),
            Arguments.of((Consumer<Req>) r -> r.email = "a\u0000@b.lk", "email"),
            Arguments.of((Consumer<Req>) r -> r.address = nul, "address"),
            Arguments.of((Consumer<Req>) r -> r.emergencyContact = new EmergencyContactInput(nul, "SPOUSE",
                "0712345679"), "emergencyContact.name"),
            Arguments.of((Consumer<Req>) r -> r.allergies = List.of(new AllergyInput(nul, null, null, null)),
                "allergies[0].substance"),
            Arguments.of((Consumer<Req>) r -> r.allergies = List.of(new AllergyInput("S", null, null, nul)),
                "allergies[0].reaction"),
            Arguments.of((Consumer<Req>) r -> r.privacyNotice = new PrivacyNoticeInput(true, "PATIENT", nul, null, null, null, null),
                "privacyNotice.guardianName"));
    }

    /** PostgreSQL refuses a NUL character in text, so it must be a validation issue, never a database error. */
    @ParameterizedTest(name = "{1}")
    @MethodSource("textFieldsWithNul")
    void aNulCharacterIsRefused(Consumer<Req> change, String field) {
        assertThat(validate(change)).contains(issue(field, "Pattern"));
    }

    @Test
    void allergyStatusRules() {
        assertThat(validate(r -> r.allergyStatus = "NOT_RECORDED")).contains(issue("allergyStatus", "Pattern"));
        assertThat(validate(r -> r.allergies = List.of())).contains(issue("allergies", "NotEmpty"));
        assertThat(validate(r -> r.allergies = null)).contains(issue("allergies", "NotEmpty"));
        assertThat(validate(r -> r.allergyStatus = "NONE_KNOWN")).contains(issue("allergies", "Size"));
        assertThat(validate(r -> { r.allergyStatus = "NONE_KNOWN"; r.allergies = List.of(); })).isEmpty();
        assertThat(validate(r -> r.allergies = List.of(new AllergyInput(" ", null, null, null))))
            .contains(issue("allergies[0].substance", "NotBlank"));
    }

    @Test
    void privacyNoticeMustBeSigned() {
        assertThat(validate(r -> r.privacyNotice = new PrivacyNoticeInput(false, "PATIENT", null, null, null, null, null)))
            .contains(issue("privacyNotice.signed", "AssertTrue"));
        assertThat(validate(r -> r.privacyNotice = new PrivacyNoticeInput(null, "PATIENT", null, null, null, null, null)))
            .contains(issue("privacyNotice.signed", "AssertTrue"));
        assertThat(validate(r -> r.privacyNotice = new PrivacyNoticeInput(true, "GUARDIAN", null, "SPOUSE", null, null, null)))
            .contains(issue("privacyNotice.guardianName", "NotNull"));
        assertThat(validate(r -> r.privacyNotice = new PrivacyNoticeInput(true, "GUARDIAN", " ", "SPOUSE", null, null, null)))
            .contains(issue("privacyNotice.guardianName", "NotBlank"));
    }

    @Test
    void guardianBoundary() {
        assertThat(validate(r -> r.dateOfBirth = TODAY.minusYears(18))).isEmpty();
        assertThat(validate(r -> r.dateOfBirth = TODAY.minusYears(18).plusDays(1)))
            .contains(issue("privacyNotice.signedBy", "GuardianRequired"));
        assertThat(validate(r -> { r.dateOfBirth = null; r.ageYears = 17; }))
            .contains(issue("privacyNotice.signedBy", "GuardianRequired"));
        assertThat(validate(r -> {
            r.dateOfBirth = TODAY;
            r.privacyNotice = new PrivacyNoticeInput(true, "GUARDIAN", "Guardian Name", "SPOUSE", null, null, null);
        })).isEmpty();
        assertThat(validate(r -> {
            r.dateOfBirth = TODAY;
            r.privacyNotice = new PrivacyNoticeInput(true, "NEXT_OF_KIN", "Kin Name", "SPOUSE", null, null, null);
        })).contains(issue("privacyNotice.signedBy", "GuardianRequired"));
    }

    @Test
    void whoeverSignsForThePatientSaysHowTheyAreRelated() {
        assertThat(validate(r -> r.privacyNotice =
            new PrivacyNoticeInput(true, "NEXT_OF_KIN", "Kin Name", null, null, null, null)))
            .contains(issue("privacyNotice.guardianRelationshipCode", "NotNull"));
        assertThat(validate(r -> r.privacyNotice =
            new PrivacyNoticeInput(true, "NEXT_OF_KIN", "Kin Name", "NOPE", null, null, null)))
            .contains(issue("privacyNotice.guardianRelationshipCode", "UnknownCode"));
    }

    static Stream<Arguments> codeFields() {
        return Stream.of(
            Arguments.of("titleCode", (Consumer<Req>) r -> r.titleCode = "NOPE", "titleCode"),
            Arguments.of("sexCode", (Consumer<Req>) r -> r.sexCode = "NOPE", "sexCode"),
            Arguments.of("referredByCode", (Consumer<Req>) r -> r.referredByCode = "NOPE", "referredByCode"),
            Arguments.of("cityCode", (Consumer<Req>) r -> r.cityCode = "NOPE", "cityCode"),
            Arguments.of("relationship", (Consumer<Req>) r -> r.emergencyContact =
                new EmergencyContactInput("C", "NOPE", "0712345679"), "emergencyContact.relationshipCode"),
            Arguments.of("allergyType", (Consumer<Req>) r -> r.allergies =
                List.of(new AllergyInput("S", "NOPE", "SEV_A", null)), "allergies[0].allergyTypeCode"),
            Arguments.of("severity", (Consumer<Req>) r -> r.allergies =
                List.of(new AllergyInput("S", "TYPE_A", "NOPE", null)), "allergies[0].severityCode"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("codeFields")
    void unknownCodeIsRefusedForEachList(String name, Consumer<Req> change, String field) {
        assertThat(validate(change)).contains(issue(field, "UnknownCode"));
    }

    @Test
    void inactiveCodeIsRefused() {
        assertThat(validate(r -> r.cityCode = "OLD_CITY")).contains(issue("cityCode", "UnknownCode"));
    }

    @Test
    void invalidLanguageOrPatientTypeRefused() {
        assertThat(validate(r -> r.language = "FR")).contains(issue("language", "Pattern"));
        assertThat(validate(r -> r.patientType = "FREE")).contains(issue("patientType", "Pattern"));
    }

    @Test
    void issuesNeverCarryTheRejectedValue() {
        assertThat(validate(r -> r.mobile = "9999")).allSatisfy(i -> assertThat(i.messageKey()).doesNotContain("9999"));
    }

    private static QuickRegisterPatientRequest quick(Consumer<QuickBuilder> change) {
        QuickBuilder b = new QuickBuilder();
        change.accept(b);
        return new QuickRegisterPatientRequest(b.titleCode, b.firstName, b.lastName, b.sexCode, b.dateOfBirth,
            b.ageYears, b.mobile, b.language, b.patientType, b.privacyNotice);
    }

    static final class QuickBuilder {
        String titleCode;
        String firstName = "Test";
        String lastName;
        String sexCode = "MALE";
        LocalDate dateOfBirth;
        Integer ageYears = 30;
        String mobile = "0712345678";
        String language = "EN";
        String patientType = "NON_PAYING";
        PrivacyNoticeInput privacyNotice = new PrivacyNoticeInput(true, "PATIENT", null, null, null, null, null);
    }

    private static List<FieldIssue> validateQuick(Consumer<QuickBuilder> change) {
        return PatientRegistrationValidator.validateQuick(quick(change), RULES, CODES, TODAY);
    }

    @Test
    void quickNeedsOnlyItsFields() {
        assertThat(validateQuick(b -> { })).isEmpty();
        assertThat(validateQuick(b -> b.mobile = null)).contains(issue("mobile", "NotNull"));
    }

    @Test
    void quickChecksGuardianAndPhone() {
        assertThat(validateQuick(b -> b.ageYears = 10)).contains(issue("privacyNotice.signedBy", "GuardianRequired"));
        assertThat(validateQuick(b -> b.mobile = "12")).contains(issue("mobile", "PhoneDigits"));
        assertThat(validateQuick(b -> b.titleCode = "NOPE")).contains(issue("titleCode", "UnknownCode"));
    }

    @Test
    void ageGivesEstimatedDob() {
        assertThat(PatientRegistrationValidator.dateOfBirth(null, 30, TODAY)).isEqualTo(LocalDate.of(1996, 12, 20));
        assertThat(PatientRegistrationValidator.dateOfBirth(LocalDate.of(1990, 4, 1), null, TODAY))
            .isEqualTo(LocalDate.of(1990, 4, 1));
    }
}
