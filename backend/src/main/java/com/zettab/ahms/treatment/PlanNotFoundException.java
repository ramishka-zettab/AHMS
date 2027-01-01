package com.zettab.ahms.treatment;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** No plan or patient has the id or number. */
@ResponseStatus(HttpStatus.NOT_FOUND)
public class PlanNotFoundException extends RuntimeException {

    PlanNotFoundException() {
        super("No such plan");
    }
}
