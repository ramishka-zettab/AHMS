package com.zettab.ahms.pharmacy;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** The code is taken, or someone else changed the material first. */
@ResponseStatus(HttpStatus.CONFLICT)
public class RawMaterialConflictException extends RuntimeException {

    RawMaterialConflictException(String reason) {
        super(reason);
    }
}
