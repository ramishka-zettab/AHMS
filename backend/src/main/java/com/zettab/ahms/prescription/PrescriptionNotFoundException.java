package com.zettab.ahms.prescription;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

@ResponseStatus(HttpStatus.NOT_FOUND)
class PrescriptionNotFoundException extends RuntimeException {

    PrescriptionNotFoundException() {
        super("Prescription not found");
    }
}
