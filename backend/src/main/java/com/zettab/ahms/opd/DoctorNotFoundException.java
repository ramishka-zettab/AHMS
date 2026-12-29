package com.zettab.ahms.opd;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** No doctor profile or session has the id. */
@ResponseStatus(HttpStatus.NOT_FOUND)
public class DoctorNotFoundException extends RuntimeException {
    DoctorNotFoundException() {
        super("Doctor or session not found");
    }
}
