package com.zettab.ahms.treatment;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** Someone else changed the plan first, or the request key already made another plan. */
@ResponseStatus(HttpStatus.CONFLICT)
public class PlanConflictException extends RuntimeException {

    PlanConflictException(String reason) {
        super(reason);
    }
}
