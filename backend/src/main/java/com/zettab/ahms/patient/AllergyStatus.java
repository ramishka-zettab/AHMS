package com.zettab.ahms.patient;

/**
 * The values of the patient.allergy_status CHECK in V010. Full registration accepts only {@link #NONE_KNOWN} and
 * {@link #RECORDED}; {@link #NOT_RECORDED} is what quick registration stores.
 */
enum AllergyStatus {
    NOT_RECORDED, NONE_KNOWN, RECORDED
}
