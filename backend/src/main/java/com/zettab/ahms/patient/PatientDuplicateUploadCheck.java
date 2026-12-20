package com.zettab.ahms.patient;

import com.zettab.ahms.patient.duplicate.DuplicateCheckService;
import com.zettab.ahms.sync.PostUploadCheck;
import org.springframework.stereotype.Component;

/**
 * Runs the duplicate-patient check after an offline registration has committed, as the [PLAN] offline row asks:
 * "the permanent number is issued on upload, and the duplicate check runs then". Other change types are ignored.
 */
@Component
class PatientDuplicateUploadCheck implements PostUploadCheck {

    private final PatientRegistrationService service;
    private final DuplicateCheckService duplicates;

    PatientDuplicateUploadCheck(PatientRegistrationService service, DuplicateCheckService duplicates) {
        this.service = service;
        this.duplicates = duplicates;
    }

    @Override
    public void afterApplied(AppliedChange change) {
        if (!PatientRegisterSyncHandler.CHANGE_TYPE.equals(change.changeType()) || change.entityId() == null) {
            return;
        }
        service.idForPid(change.entityId()).ifPresent(duplicates::checkPatient);
    }
}
