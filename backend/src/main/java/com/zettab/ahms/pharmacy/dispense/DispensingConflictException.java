package com.zettab.ahms.pharmacy.dispense;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

@ResponseStatus(HttpStatus.CONFLICT)
class DispensingConflictException extends RuntimeException {

    DispensingConflictException(String message) {
        super(message);
    }
}
