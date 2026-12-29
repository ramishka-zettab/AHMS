package com.zettab.ahms.opd;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** The user already has a profile, the profile changed since it was read, or the session overlaps another one. */
@ResponseStatus(HttpStatus.CONFLICT)
public class DoctorConflictException extends RuntimeException {
    DoctorConflictException(String message) {
        super(message);
    }
}
