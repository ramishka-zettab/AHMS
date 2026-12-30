package com.zettab.ahms.patient;

/**
 * The privacy notice (PDPA consent) signed at registration, and who signed it.
 *
 * @param guardianName             who signed for the patient; required unless the patient signed
 * @param guardianRelationshipCode their relationship to the patient, from the {@code relationship} list; as above
 * @param noticeVersion            the version shown to the signer; absent means the one in force at registration
 * @param photoConsent             true when consent to clinical photographs was also given
 * @param researchConsent          true when consent to research use was also given
 */
public record PrivacyNoticeInput(Boolean signed, String signedBy, String guardianName,
        String guardianRelationshipCode, Integer noticeVersion, Boolean photoConsent, Boolean researchConsent) {
}
