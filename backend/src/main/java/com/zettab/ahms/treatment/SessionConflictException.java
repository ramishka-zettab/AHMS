package com.zettab.ahms.treatment;


import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** The session is not in a state that allows the action any more. */
@ResponseStatus(HttpStatus.CONFLICT)
public class SessionConflictException extends RuntimeException {

    SessionConflictException(String reason) {
        super(reason);
    }
}
