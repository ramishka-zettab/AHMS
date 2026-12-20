package com.zettab.ahms.patient;

/** One allergy named at registration. The codes are item codes of the allergy_type and allergy_severity lists. */
public record AllergyInput(String substance, String allergyTypeCode, String severityCode, String reaction) {
}
