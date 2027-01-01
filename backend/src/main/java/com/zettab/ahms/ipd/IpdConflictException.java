package com.zettab.ahms.ipd;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** Someone else changed the ward, room or bed first. */
@ResponseStatus(HttpStatus.CONFLICT)
public class IpdConflictException extends RuntimeException {

    IpdConflictException() {
        super("It was changed by someone else");
    }
}
