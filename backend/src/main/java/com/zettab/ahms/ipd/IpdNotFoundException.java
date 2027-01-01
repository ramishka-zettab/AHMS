package com.zettab.ahms.ipd;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** No such ward, room or bed, or not one the user may see. */
@ResponseStatus(HttpStatus.NOT_FOUND)
public class IpdNotFoundException extends RuntimeException {

    IpdNotFoundException() {
        super("No such ward, room or bed");
    }
}
