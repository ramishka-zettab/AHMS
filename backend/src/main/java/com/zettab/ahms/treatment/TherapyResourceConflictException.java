package com.zettab.ahms.treatment;


import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** The room name or the account is taken, or someone else changed the room or therapist first. */
@ResponseStatus(HttpStatus.CONFLICT)
public class TherapyResourceConflictException extends RuntimeException {

    TherapyResourceConflictException(String reason) {
        super(reason);
    }
}
