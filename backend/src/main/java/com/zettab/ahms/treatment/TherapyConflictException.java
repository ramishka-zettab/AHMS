package com.zettab.ahms.treatment;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** The name is taken, or someone else changed the therapy first. */
@ResponseStatus(HttpStatus.CONFLICT)
public class TherapyConflictException extends RuntimeException {

    TherapyConflictException(String reason) {
        super(reason);
    }
}
