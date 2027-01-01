package com.zettab.ahms.treatment;


import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** No therapy room or therapist has the id. */
@ResponseStatus(HttpStatus.NOT_FOUND)
public class TherapyResourceNotFoundException extends RuntimeException {

    TherapyResourceNotFoundException() {
        super("No such room or therapist");
    }
}
