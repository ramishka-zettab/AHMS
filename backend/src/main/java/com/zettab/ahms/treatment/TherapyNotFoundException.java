package com.zettab.ahms.treatment;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

@ResponseStatus(HttpStatus.NOT_FOUND)
public class TherapyNotFoundException extends RuntimeException {

    TherapyNotFoundException() {
        super("No such therapy");
    }
}
