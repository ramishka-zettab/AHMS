package com.zettab.ahms.treatment;


import com.zettab.ahms.patient.AllergyInput;
import java.time.LocalTime;
import java.util.List;

/**
 * A session of the signed-in therapist, with what to look out for.
 *
 * @param allergyStatus {@code NOT_RECORDED}, {@code NONE_KNOWN} or {@code RECORDED}
 * @param sessionsLeft  of the package the patient's plan uses; null without a package
 */
public record MySession(long id, String pid, String patientName, String sexCode, int age, String allergyStatus,
        List<AllergyInput> allergies, String therapyNameEn, String therapyNameSi, String therapyNameTa,
        String roomName, LocalTime time, LocalTime endsAt, SessionStatus status, String reasonCode,
        Integer sessionsLeft) {
}
