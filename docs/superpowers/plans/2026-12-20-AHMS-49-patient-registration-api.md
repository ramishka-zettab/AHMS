# AHMS-49 Patient registration API Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Register a patient online (`POST /api/v1/patients`, `POST /api/v1/patients/quick`) and offline (sync change
`patient.register`). Each registration gets a unique PID from the number service, is audited, needs `patient.create`,
and goes through the duplicate check.

**Architecture:** The new code lives in package `com.zettab.ahms.patient`. A pure `PatientRegistrationValidator`
(shared by both paths) checks the fields against `RegistrationRules` (table `patient.registration_rule`) and the active
reference codes. `PatientRegistrationService` issues the PID with `NumberSequenceService`, inserts the V010 rows with
`JdbcTemplate`, audits, and calls `DuplicateCheckService`. The offline path is a `SyncChangeHandler` that calls the same
service and then `TempNumbers.map`. After commit, a `PostUploadCheck` runs the duplicate check.

**Tech Stack:** Java 21, Spring Boot 4.2 (webmvc, validation, security, JdbcTemplate), Jackson 3 (`tools.jackson.*`),
Flyway, PostgreSQL 18, JUnit 5 + AssertJ, `PostgresIntegrationTest`.

**Spec:** `docs/superpowers/specs/2026-12-20-AHMS-49-patient-registration-api.md`

## Global Constraints

- Work only in `C:/Users/ramis/Downloads/Zettab/ahms-runs/AHMS-49` on branch `feature/AHMS-49-patient-registration-api`.
- Commits: `AHMS-49: <imperative summary>`, ending with the attribution line the session gives.
- No new dependency.
- No hard-coded business values. The phone digit count and the guardian age come from `patient.registration_rule`
  only. `"PATIENT"` (doc type) and `"patient.register"` (change type) are named protocol constants.
- `MAX_AGE_YEARS = 150` and `ADDRESS_MAX = 500`, `REACTION_MAX = 500` are input-size bounds, named constants with a
  comment, not business rules.
- Audit details and error messages hold ids and codes only: never names, phone, NIC, address or allergy text.
- Exceptions only, no hand-built error bodies. Time comes from the injected `Clock`. The hospital date uses
  `NumberSequenceService.HOSPITAL_ZONE` (made `public`).
- Never edit `V001`–`V013`. The new script is `V014__patient_registration_rule.sql`. Re-check before the PR with
  `git -C <worktree> fetch origin && git -C <worktree> ls-tree --name-only origin/dev backend/src/main/resources/db/migration/`
  and renumber if another branch took V014.
- Docker is not on this PC and `AHMS_TEST_DB_URL` is not set, so every `*IT` is **skipped locally** and runs only in
  CI. Write them anyway, keep them compiling, and say in the PR that they ran only in CI. Never report a skipped IT as
  passing.
- The verify command is `cd C:/Users/ramis/Downloads/Zettab/ahms-runs/AHMS-49/backend && ./mvnw -B verify`.

## Review Focus

1. **Malformed offline payload** (wrong type, missing `registration`, a non-JSON date): must be `REJECTED
   VALIDATION_FAILED`, never `SERVER_ERROR`, which would block the device queue forever. Test:
   `PatientRegisterSyncIT.aMalformedPayloadIsRejectedNotAServerError`.
2. **Age exactly at the boundary** (birthday today, 18th birthday today, born today): a person turning
   `ADULT_AGE_YEARS` today needs no guardian. Test: `PatientRegistrationValidatorTest.guardianBoundary`.
3. **A deactivated reference code** (an admin deactivated a city): it is refused like an unknown one. Test:
   `PatientRegistrationValidatorTest.inactiveCodeIsRefused`.
4. **Invalid input consumes no PID**: validation runs before `next("PATIENT")`. Test:
   `PatientRegistrationIT.anInvalidRequestWritesNothing` (no patient row with that name, and the `PATIENT`
   `last_value` is unchanged).
5. **Offline registration replayed**: the same batch sent twice gives one patient and one mapping. A new change with
   the same temporary number is `TEMP_NUMBER_REUSED` with no second patient. Tests in `PatientRegisterSyncIT`.

---

### Task 1: `patient.registration_rule` table, seed and `RegistrationRules`

**Files:**
- Create: `backend/src/main/resources/db/migration/V014__patient_registration_rule.sql`
- Create: `backend/src/main/resources/db/migration/R__patient_registration_rule.sql`
- Create: `backend/src/main/java/com/zettab/ahms/patient/RegistrationRules.java`
- Test: `backend/src/test/java/com/zettab/ahms/patient/RegistrationRulesTest.java`
- Test: `backend/src/test/java/com/zettab/ahms/patient/RegistrationRuleSchemaIT.java`

**Interfaces:**
- Produces: `public record RegistrationRules(int phoneDigits, int adultAgeYears)` with
  `static RegistrationRules from(Map<String, Integer> values)` (throws `IllegalStateException("patient.registration_rule has no row for " + key)`),
  plus constants `PHONE_DIGITS = "PHONE_DIGITS"` and `ADULT_AGE_YEARS = "ADULT_AGE_YEARS"`. This mirrors
  `patient.duplicate.DuplicateRules`.

- [ ] **Step 1: Write the failing tests.**
  - `RegistrationRulesTest.readsBothValues`: `from(Map.of("PHONE_DIGITS",10,"ADULT_AGE_YEARS",18))` gives `(10,18)`.
  - `RegistrationRulesTest.missingRowIsAConfigurationError`: `from(Map.of("PHONE_DIGITS",10))` throws
    `IllegalStateException` with a message containing `ADULT_AGE_YEARS`.
  - `RegistrationRuleSchemaIT` (extends `PostgresIntegrationTest`, `TransactionTemplate` with `setRollbackOnly()` as
    in `DuplicateSchemaIT`):
    - `seededRowsExist`: `SELECT value ... WHERE rule_key='PHONE_DIGITS'` gives 10, and `'ADULT_AGE_YEARS'` gives 18.
    - `zeroIsRefused`: inserting `('X_TEST', 0)` fails with a message containing `registration_rule_value_positive`.
- [ ] **Step 2: Run the tests and see them fail.**
  `./mvnw -B test -Dtest=RegistrationRulesTest`. Expected: compilation fails (class missing).
- [ ] **Step 3: Write `V014`.**
  - Line 1 header: `-- Registration rules (AHMS-49): ...`, saying the settings module (AHMS-144) does not exist yet, so the
    rules an admin may change live here, as `patient.duplicate_rule` does (V012).
  - Table: `patient.registration_rule (rule_key varchar(40) PRIMARY KEY, value integer NOT NULL, updated_at timestamptz NOT NULL DEFAULT now(), CONSTRAINT registration_rule_value_positive CHECK (value > 0))`.
- [ ] **Step 4: Write `R__patient_registration_rule.sql`.**
  - Insert `('PHONE_DIGITS',10), ('ADULT_AGE_YEARS',18)` with `ON CONFLICT (rule_key) DO NOTHING`.
  - Header comment with the sources: PHONE_DIGITS from Jira AHMS-46 ("10 digits (format from settings)");
    ADULT_AGE_YEARS from Q9 standard default ("guardian for under 18"), proposed, owner approved building on it
    2026-12-19, hospital/legal approval pending.
- [ ] **Step 5: Write `RegistrationRules`.**
- [ ] **Step 6: Run the unit tests and see them pass.**
  `./mvnw -B test -Dtest=RegistrationRulesTest`. Expected: `Tests run: 2, Failures: 0`.
- [ ] **Step 7: Commit:** `AHMS-49: add patient.registration_rule with phone digits and adult age`.

### Task 2: request DTOs and `PatientRegistrationValidator` (pure, no database)

**Files:**
- Create in `backend/src/main/java/com/zettab/ahms/patient/`: `RegisterPatientRequest.java`,
  `QuickRegisterPatientRequest.java`, `EmergencyContactInput.java`, `AllergyInput.java`, `PrivacyNoticeInput.java`,
  `PatientRegistrationValidator.java`, `RefCodes.java`
- Test: `backend/src/test/java/com/zettab/ahms/patient/PatientRegistrationValidatorTest.java`

**Interfaces:**
- Produces records whose field names are exactly those of the spec's JSON:
  - `RegisterPatientRequest(String titleCode, String firstName, String lastName, String sexCode, LocalDate dateOfBirth, Integer ageYears, String nic, String language, String patientType, String referredByCode, String mobile, String otherPhone, String email, String address, String cityCode, EmergencyContactInput emergencyContact, String allergyStatus, List<AllergyInput> allergies, PrivacyNoticeInput privacyNotice)`
  - `QuickRegisterPatientRequest(String titleCode, String firstName, String lastName, String sexCode, LocalDate dateOfBirth, Integer ageYears, String mobile, String language, String patientType, PrivacyNoticeInput privacyNotice)`
  - `EmergencyContactInput(String name, String relationshipCode, String phone)`
  - `AllergyInput(String substance, String allergyTypeCode, String severityCode, String reaction)`
  - `PrivacyNoticeInput(Boolean signed, String signedBy, String guardianName)`
- Produces the interface `RefCodes { boolean isActive(String listKey, String code); }`, so the validator needs no
  database.
- Produces `final class PatientRegistrationValidator` with:
  - `static List<FieldIssue> validate(RegisterPatientRequest r, RegistrationRules rules, RefCodes codes, LocalDate today)`
  - `static List<FieldIssue> validateQuick(QuickRegisterPatientRequest r, RegistrationRules rules, RefCodes codes, LocalDate today)`
  - `static LocalDate dateOfBirth(LocalDate dateOfBirth, Integer ageYears, LocalDate today)`: the given DOB, or
    `today.minusYears(ageYears)`.
  - An empty list means valid.
  - Field names in issues are the JSON paths: `emergencyContact.phone`, `allergies[0].substance`,
    `privacyNotice.signedBy`.
  - Message codes are passed to `FieldIssue.of(field, code)` as listed in the spec's table ("Validation rules").
- Records carry no Bean Validation annotations. The validator is the only rule source, so the online and sync paths
  behave the same.

- [ ] **Step 1: Write the failing tests.**
  - Fixtures: `RULES = new RegistrationRules(10, 18)`, `TODAY = LocalDate.of(2026, 12, 20)`, and a `RefCodes` stub that
    accepts `gender/MALE`, `relationship/SPOUSE`, `city/CITY_A`, `title/MR`, `referral_source/SELF`,
    `allergy_type/TYPE_A`, `allergy_severity/SEV_A`, and refuses everything else (also `city/OLD_CITY`, which stands
    for a deactivated item). The codes are synthetic, not prototype data. A `valid()` builder gives a full request with
    no issues.
  - `validFullRequestHasNoIssues`.
  - `eachRequiredFieldIsReported`: a parameterised test, one case per required field set to null or blank:
    firstName, sexCode, mobile, language, patientType, emergencyContact, allergyStatus, privacyNotice. The issue field
    names it.
  - `cityOrAddressIsRequired`: both null gives an issue on `address`; either one alone is fine.
  - `phoneMustHaveTheConfiguredDigitCount`: `"071234567"` (9) and `"07123456789"` (11) give `mobile` with
    `validation.PhoneDigits`, and `"07123A5678"` gives the same issue. With `new RegistrationRules(9, 18)`, 9 digits
    are valid. This proves the value comes from the rule.
  - `otherPhoneAndEmergencyPhoneFollowTheSameRule`.
  - `exactlyOneOfDobOrAge`: neither gives `dateOfBirth` with `validation.NotNull`; both give `ageYears` with
    `validation.OnlyOne`.
  - `futureDobRefused` (`validation.PastOrPresent`); `ageOutOfRangeRefused` (-1 and 151 give `validation.Range`).
  - `allergyStatusRules`:
    - `NOT_RECORDED` in full gives `allergyStatus` with `validation.Pattern`;
    - `RECORDED` with an empty list gives `allergies` with `validation.NotEmpty`;
    - `NONE_KNOWN` with one allergy gives `allergies` with `validation.Size`;
    - a blank substance gives `allergies[0].substance`.
  - `privacyNoticeMustBeSigned`: `signed=false` gives `privacyNotice.signed` with `validation.AssertTrue`;
    `signedBy=GUARDIAN` with no `guardianName` gives `privacyNotice.guardianName`.
  - `guardianBoundary`, with no guardian:
    - DOB `TODAY.minusYears(18)` is valid;
    - DOB `TODAY.minusYears(18).plusDays(1)` gives `privacyNotice.signedBy` with `validation.GuardianRequired`;
    - `ageYears=17` gives the same issue;
    - DOB = `TODAY` with `signedBy=GUARDIAN` and a name is valid.
  - `unknownCodeIsRefusedForEachList`: a parameterised test over titleCode, sexCode, referredByCode, cityCode,
    emergencyContact.relationshipCode, allergies[0].allergyTypeCode and allergies[0].severityCode, each set to
    `"NOPE"`. Expected issue: `validation.UnknownCode` on that path.
  - `inactiveCodeIsRefused`: `cityCode="OLD_CITY"` gives `cityCode` with `validation.UnknownCode`.
  - `invalidLanguageOrPatientTypeRefused`: `"FR"` and `"FREE"` give `validation.Pattern`.
  - `quickNeedsOnlyItsFields`: a quick request with name, sex, age 30, mobile, language, patientType and a signed notice
    has no issues. A missing mobile gives `mobile` with `validation.NotNull`.
  - `quickChecksGuardianAndPhone`.
  - `ageGivesEstimatedDob`: `dateOfBirth(null, 30, TODAY)` is `1996-12-20`.
- [ ] **Step 2: Run the tests and see them fail.**
  `./mvnw -B test -Dtest=PatientRegistrationValidatorTest`. Expected: compilation fails.
- [ ] **Step 3: Implement the DTOs, `RefCodes` and the validator.**
  - Language values `EN|SI|TA`, patient types `PAYING|NON_PAYING`, signers `PATIENT|GUARDIAN|NEXT_OF_KIN`, and full
    allergy statuses `NONE_KNOWN|RECORDED`: take them from small package-private enums `PatientLanguage`,
    `PatientType`, `ConsentSigner` and `AllergyStatus` (the V010 CHECK values).
  - Age for the guardian rule: `Period.between(dob, today).getYears() < rules.adultAgeYears()`.
  - Email: `jakarta.validation.constraints.Email` cannot run outside Bean Validation, so check it with a named
    `EMAIL_SHAPE = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")` (`validation.Email`).
- [ ] **Step 4: Run the tests and see them pass.** Same command. Expected: 0 failures.
- [ ] **Step 5: Commit:** `AHMS-49: add registration request records and validator`.

### Task 3: `PatientRegistrationService` and online endpoints

**Files:**
- Modify: `backend/src/main/java/com/zettab/ahms/numbering/NumberSequenceService.java:34`. Make `HOSPITAL_ZONE`
  `public` (no other change).
- Create: `backend/src/main/java/com/zettab/ahms/patient/PatientRegistrationService.java`
- Create: `backend/src/main/java/com/zettab/ahms/patient/PatientRegistrationController.java`
- Create: `backend/src/main/java/com/zettab/ahms/patient/PatientRegistrationView.java`
- Test: `backend/src/test/java/com/zettab/ahms/patient/PatientRegistrationIT.java`

**Interfaces:**
- Consumes: Task 1 `RegistrationRules.from`, Task 2 validator and DTOs, `NumberSequenceService.next(String)`,
  `ReferenceDataService.find(String)` (`RefList.items()`, `RefItem.code()`, `RefItem.active()`),
  `AuditService.record(AuditEvent)`, `DuplicateCheckService.checkPatient(long)`.
- Produces:
  - `public record PatientRegistrationView(long id, String pid, boolean quickRegistered)`
  - `@Service public class PatientRegistrationService`, with a package-private constructor
    `(JdbcTemplate, NumberSequenceService, ReferenceDataService, AuditService, DuplicateCheckService, Clock)`:
    - `public static final String PATIENT_DOC_TYPE = "PATIENT"` and `static final String AUDIT_ACTION = "PATIENT_REGISTERED"`
    - `@Transactional public PatientRegistrationView register(RegisterPatientRequest r, String userId, String ip)`
    - `@Transactional public PatientRegistrationView registerQuick(QuickRegisterPatientRequest r, String userId, String ip)`
    - `@Transactional public PatientRegistrationView registerOffline(RegisterPatientRequest full, QuickRegisterPatientRequest quick, String userId, String deviceId, String ip, Instant eventAt)`.
      Exactly one of `full` and `quick` is non-null. It does not call the duplicate check; Task 4's `PostUploadCheck`
      does.
    - `public Optional<Long> idForPid(String pid)`
- Behaviour, for all three register methods:
  1. Load the rules (`SELECT rule_key, value FROM patient.registration_rule`).
  2. Validate with the hospital date: `LocalDate.ofInstant(at, NumberSequenceService.HOSPITAL_ZONE)`, where `at` is
     `clock.instant()` online and `eventAt` offline. Any issue throws `new InvalidInputException(issues)` **before**
     `next(PATIENT_DOC_TYPE)`.
  3. Insert the rows:
     - `patient`: trimmed names, `dob_estimated = (ageYears != null)`, `allergy_status` =
       request value or `NOT_RECORDED` for quick, `quick_registered`.
     - `patient_contact`: `mobile`, `other_phone`, `email`, `address`, `city_code`.
     - `emergency_contact`: full only.
     - `allergy`: one row per item, `recorded_by = Long.parseLong(userId)`, `recorded_at = at`.
     - `consent`: `consent_type='PDPA'`, `signed_by`, `guardian_name`, `signed_at = at`.
  4. Audit with `new AuditEvent(userId, deviceId /*null online*/, ip, AUDIT_ACTION, "patient", String.valueOf(id), null, null, Map.of("pid", pid, "quick", ..., "offline", ...))`.
  5. Online only: `duplicates.checkPatient(id)`.
- `RefCodes` implementation inside the service: `refData.find(list).map(l -> l.items().stream().anyMatch(i -> i.active() && i.code().equals(code))).orElse(false)`.
- Controller:
  - `@RestController @RequestMapping("/api/v1/patients") @PreAuthorize("hasPermission(null, 'patient.create')")`,
    with a package-private constructor.
  - `@PostMapping @ResponseStatus(HttpStatus.CREATED) PatientRegistrationView register(@RequestBody RegisterPatientRequest body, @AuthenticationPrincipal AhmsPrincipal p, HttpServletRequest req)`.
  - `@PostMapping("/quick")`: the same for `QuickRegisterPatientRequest`.
  - It passes `p.userId()` and `req.getRemoteAddr()`. There is no `@Valid`, because the records carry no annotations
    and the service validates.

- [ ] **Step 1: Write the failing `PatientRegistrationIT`.**
  - Setup:
    - Extends `PostgresIntegrationTest`; HTTP helper as in `TempNumbersIT.send`.
    - The test user is a real `core.app_user`: insert as in `PatientSchemaIT.user()` and use its id as `X-Test-User`,
      because `allergy.recorded_by` is a foreign key.
    - Grants `REC = "patient.create:F"`.
    - `@BeforeAll`-style setup adds synthetic reference items with unique codes through
      `ReferenceDataService.addItem("city", new NewRefItem("ZCITY"+rand, new RefLabels("Test city", null, null), null), "it", null)`,
      and the same for `allergy_type` and `allergy_severity`. All three lists are empty in the seed.
    - Names are unique per test (`DuplicateFixtures`-style random letters), mobiles are 10 random digits, and the
      DOB is unique.
  - `fullRegistrationReturns201WithAPid`:
    - status 201; `pid` matches `^PID\d{6,}$` and equals `patient.pid` for the returned `id`;
    - one `patient_contact`, one `emergency_contact`, one `allergy` (`recorded_by` = user id) and one `consent` row
      (`consent_type='PDPA'`, `signed_by='PATIENT'`);
    - `quick_registered=false`, `allergy_status='RECORDED'`.
  - `twoRegistrationsGetDifferentPids`.
  - `ageGivesAnEstimatedDateOfBirth`: `ageYears=40` gives `dob_estimated=true` and
    `date_of_birth = LocalDate.now(Asia/Colombo).minusYears(40)`.
  - `quickRegistrationStoresNotRecordedAllergyStatus`: POST `/quick` returns 201, `quickRegistered=true`; the row has
    `allergy_status='NOT_RECORDED'`, `quick_registered=true`, no emergency contact row, and one PDPA consent.
  - `anInvalidRequestWritesNothing`:
    - a 9-digit mobile returns 400 with `code=VALIDATION_FAILED` and a `fieldErrors` entry
      `{"field":"mobile","messageKey":"validation.PhoneDigits"}`;
    - the body does not contain the typed mobile;
    - no `patient` row with that first name;
    - `core.number_sequence.last_value` for `PATIENT` is unchanged.
  - `missingEmergencyContactAndUnknownCityAre400`.
  - `minorWithoutGuardianIs400`.
  - `thePhoneDigitCountComesFromTheSetting`:
    - `UPDATE patient.registration_rule SET value=9 WHERE rule_key='PHONE_DIGITS'`; a 9-digit mobile now returns 201;
    - restore 10 in `finally`.
  - `registrationIsAuditedWithReferencesOnly`:
    - an `audit.audit_event` row with `action='PATIENT_REGISTERED'`, `entity_id` = id and `user_id` = user;
    - `details->>'pid'` = pid, `quick` = `false`, `offline` = `false`;
    - `details::text` does not contain the first name, the mobile or the address.
  - `notSignedInIs401`: both paths.
  - `nurseIsRefused`:
    - grants are the NURSE defaults from `R__core_role_defaults.sql`:
      `"patient.view:F,consultation.view:L,bed.allocate:F,nursing.note:F,vitals.record:F,mar.administer:F,dayprint.print:F"`;
    - POST `/api/v1/patients` and `/quick` each return 403 with `"code":"FORBIDDEN"`;
    - one `ACCESS_REFUSED` audit row for that user per call (as in `PermissionRefusalIT`);
    - no patient row with that name.
  - `aSecondPatientWithTheSameNameAndDobIsFlagged`: register twice with the same name and DOB; a
    `patient.duplicate_flag` row exists for the pair (`least/greatest` of the two ids).
- [ ] **Step 2: Run it.**
  `./mvnw -B verify -Dit.test=PatientRegistrationIT -Dtest=NoSuchTest -Dsurefire.failIfNoSpecifiedTests=false`.
  Expected locally: compilation fails (classes missing). After the code exists, the ITs are *skipped* ("No Docker and
  no AHMS_TEST_DB_URL"). Record that they are skipped, not passing.
- [ ] **Step 3: Implement the service, view and controller, and the one-word `HOSPITAL_ZONE` change.**
- [ ] **Step 4: Run the full build.**
  `./mvnw -B verify`. Expected: `BUILD SUCCESS`, 0 failures, and `EndpointGuardArchTest` green. `PermissionKeysExistIT`
  and the new ITs are skipped locally and run in CI.
- [ ] **Step 5: Commit:** `AHMS-49: add online patient registration endpoints`.

### Task 4: offline `patient.register` handler and post-upload duplicate check

**Files:**
- Create: `backend/src/main/java/com/zettab/ahms/patient/PatientRegisterSyncHandler.java`
- Create: `backend/src/main/java/com/zettab/ahms/patient/PatientDuplicateUploadCheck.java`
- Test: `backend/src/test/java/com/zettab/ahms/patient/PatientRegisterSyncIT.java`

**Interfaces:**
- Consumes: Task 3 `registerOffline`, `idForPid` and `PATIENT_DOC_TYPE`; `TempNumbers.map(String deviceId, String docType, String tempNumber, String permanentNumber, String userId, String ipAddress)`;
  `ChangeContext`; `JsonMapper` bean (`tools.jackson.databind.json.JsonMapper`, as in `ApiErrorWriter`);
  `DuplicateCheckService.checkPatient(long)`.
- Produces:
  - `@Component class PatientRegisterSyncHandler implements SyncChangeHandler`:
    - `CHANGE_TYPE = "patient.register"`; `requiredPermission()` returns `"patient.create"`;
      `remapsTempNumbers()` returns `false`.
    - `apply` reads `tempNumber` (text, not blank, ≤ 60; else `InvalidInputException` on `tempNumber`), `quick`
      (boolean, default false) and `registration` (an object).
    - It converts `registration` with `json.treeToValue(node, RegisterPatientRequest.class | QuickRegisterPatientRequest.class)`.
      Any `tools.jackson.core.JacksonException` or `IllegalArgumentException` becomes
      `new InvalidInputException(List.of(FieldIssue.of("registration", "invalid")))`.
    - It calls `service.registerOffline(..., ctx.principal().userId(), ctx.deviceId(), ctx.ipAddress(), ctx.eventAt())`,
      then `tempNumbers.map(ctx.deviceId(), PATIENT_DOC_TYPE, tempNumber, view.pid(), userId, ip)`.
    - It returns `view.pid()`.
  - `@Component class PatientDuplicateUploadCheck implements PostUploadCheck`. For
    `changeType().equals(PatientRegisterSyncHandler.CHANGE_TYPE)` with a non-null `entityId`, it calls
    `service.idForPid(entityId).ifPresent(duplicates::checkPatient)`. Other types are ignored.

- [ ] **Step 1: Write the failing `PatientRegisterSyncIT`.**
  - Setup:
    - Device: `devices.register(name, "Reception", false, "reg-it")`, as in `TempNumbersIT`.
    - The user is a real `app_user` id; grants `patient.create:F`.
    - Payloads are built from the same synthetic data as Task 3.
    - The temporary number is `"TMP-" + device + "-0001"`.
  - `anOfflineRegistrationGetsAPidAndAMapping`:
    - the result is `APPLIED` and `entityId` matches `^PID\d{6,}$`;
    - a patient row with that pid;
    - `sync.temp_number_map` maps temp → pid for the device;
    - the `PATIENT_REGISTERED` audit row has `device_id` = device and `details->>'offline'` = `true`;
    - `consent.signed_at` equals the change's `eventAt`.
  - `anOfflineQuickRegistrationIsNotRecorded`: `quick=true` gives `quick_registered=true` and
    `allergy_status='NOT_RECORDED'`.
  - `anInvalidRegistrationIsRejectedAndLeavesNothing`:
    - a 9-digit mobile gives `REJECTED` with code `VALIDATION_FAILED`;
    - no patient with that name and no mapping row.
  - `aMalformedPayloadIsRejectedNotAServerError`: `registration` = `"x"` and `dateOfBirth` = `"notadate"` both give
    `REJECTED VALIDATION_FAILED`, and the next change in the same batch is still processed.
  - `theSameBatchSentTwiceMakesOnePatient`: the second response is replayed; one patient and one mapping.
  - `aReusedTemporaryNumberIsRefused`: a new change (seq 2) with the same `tempNumber` and another name gives
    `REJECTED TEMP_NUMBER_REUSED`, and no patient with the second name.
  - `anUploaderWithoutPatientCreateIsRefused`: nurse grants (Task 3 list) give `REJECTED FORBIDDEN` and no patient.
  - `theDuplicateCheckRunsAfterUpload`: an online patient, then an offline one with the same name and DOB, gives a
    `duplicate_flag` for the pair.
- [ ] **Step 2: Run the build.**
  `./mvnw -B verify`. Expected: compilation fails until the classes exist; after that, the ITs are skipped locally.
- [ ] **Step 3: Implement the handler and the check.**
- [ ] **Step 4: Run the full build.**
  `./mvnw -B verify`. Expected: `BUILD SUCCESS`. The existing `TempNumbersIT` still compiles; its `CHECKED`
  assertions are unaffected, because the new check ignores `test.register`.
- [ ] **Step 5: Commit:** `AHMS-49: register patients from offline uploads with TMP to PID mapping`.

### Task 5: docs and changelog

**Files:**
- Create: `docs/api/patient-registration.md`. It holds the contract, the field rules table, offline payload, settings,
  audit and permission, copied in short form from the spec. It links the spec and `temp-numbers.md`.
- Modify: `docs/database.md`.
  - Lines 264–265: the phone length is now checked by the API against `patient.registration_rule.PHONE_DIGITS`, and the
    Q9 rules are enforced in `PatientRegistrationValidator`.
  - After line 268, add one line for `patient.registration_rule (rule_key PK, value > 0)`: seeded by
    `R__patient_registration_rule.sql` (insert-only); the settings screen is a follow-up.
  - Add `registration_rule` to the patient ER diagram.
- Modify: `docs/api/temp-numbers.md`. Under "Not done", the `patient.register` handler (AHMS-49) is now built. Change
  "The duplicate check (AHMS-56) implements it" to "`PatientDuplicateUploadCheck` (AHMS-49) implements it for
  `patient.register`".
- Modify: `CHANGELOG.md`. Add under `## [Unreleased]` → `### Added` (top):

  > - AHMS-49: patient registration API, so reception can register a patient and get a unique number online and
  >   offline (SC1). `POST /api/v1/patients` checks the Q9 required fields (full name, sex, date of birth or age,
  >   phone, city or address, emergency contact, paying or non-paying, language, allergy status, signed privacy
  >   notice; a guardian signs under the adult age). `POST /api/v1/patients/quick` registers a walk-in with name, sex,
  >   age, mobile, paying or non-paying, language and privacy notice, and stores allergy status "Not recorded". Every
  >   lookup code must be an active item of its reference list. The PID comes from the number sequence service.
  >   Offline computers send the sync change `patient.register` with their `TMP-` number; the server issues the PID
  >   and records the mapping. Both need `patient.create` (a nurse is refused), are audited (`PATIENT_REGISTERED`, ids
  >   only) and run the duplicate check. The phone digit count (10, from the AHMS-46 issue) and the adult age (18, Q9
  >   default, not hospital-approved) are rows in the new table `patient.registration_rule` (`V014`), not code. Not
  >   done: photo (file upload), the settings screen for these rules, the registration form. Integration tests ran in
  >   CI only (no Docker locally). See [patient-registration](docs/api/patient-registration.md) and the
  >   [plan](docs/superpowers/plans/2026-12-20-AHMS-49-patient-registration-api.md).

- [ ] **Step 1: Write the docs.**
- [ ] **Step 2: Check them.**
  Read the diff (`git -C <worktree> diff --stat` and `git diff docs CHANGELOG.md`). Expected: only these four doc
  files, no personal or demo data.
- [ ] **Step 3: Commit:** `AHMS-49: document patient registration API`.

### Task 6: final verification

- [ ] **Step 1: Run the full build.**
  `cd C:/Users/ramis/Downloads/Zettab/ahms-runs/AHMS-49/backend && ./mvnw -B verify`. Expected: `BUILD SUCCESS`, 0
  failures and 0 errors. Write down the exact Tests run/skipped counts; the skipped ITs are expected locally.
- [ ] **Step 2: Re-check the migration number on `origin/dev`.** See Global Constraints; renumber `V014` if it clashes.
- [ ] **Step 3: Write the PR description.**
  - The Evidence / Gaps / Criteria check from the spec's "Acceptance criteria" table, with the
    `ahms-backend-module` endpoint checklist ticked.
  - Offline mode declared: sync `patient.register`.
  - Under Gaps:
    - no new dependency;
    - ITs ran in CI only;
    - the three open points from the spec;
    - a follow-up Jira for the registration rules settings screen.
  - The PR touches personal data, so `/security-review` runs before review round 1, under the CLAUDE.md review-fix
    loop.

## What changed from the plan

- Locally the full `./mvnw -B verify` hung in the integration-test phase (Testcontainers Docker detection, no Docker
  on this PC), so the local check was `./mvnw -B verify -DskipITs` (all unit tests, ITs compiled). The ITs ran in CI.
- The sync handler also refuses a non-boolean `quick` as `VALIDATION_FAILED`, so a malformed payload never reaches the
  service.
- `docs/api/temp-numbers.md`: the stale "Not done: the duplicate check itself (AHMS-56)" line was removed, since
  AHMS-56 is merged.
