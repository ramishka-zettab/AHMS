package com.zettab.ahms.opd;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** No visit or appointment has the id. */
@ResponseStatus(HttpStatus.NOT_FOUND)
public class VisitNotFoundException extends RuntimeException {
    VisitNotFoundException() {
        super("Visit or appointment not found");
    }
}
