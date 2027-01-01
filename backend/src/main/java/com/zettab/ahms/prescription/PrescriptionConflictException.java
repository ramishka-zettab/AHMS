package com.zettab.ahms.prescription;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

@ResponseStatus(HttpStatus.CONFLICT)
class PrescriptionConflictException extends RuntimeException {

    PrescriptionConflictException(String message) {
        super(message);
    }
}
