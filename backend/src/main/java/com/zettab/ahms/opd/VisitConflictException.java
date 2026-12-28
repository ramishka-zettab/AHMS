package com.zettab.ahms.opd;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** The visit or appointment is not in a state that allows the action. */
@ResponseStatus(HttpStatus.CONFLICT)
public class VisitConflictException extends RuntimeException {
    VisitConflictException(String message) {
        super(message);
    }
}
