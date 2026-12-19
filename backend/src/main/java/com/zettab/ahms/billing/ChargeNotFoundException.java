package com.zettab.ahms.billing;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** No charge has this id. Becomes a 404. */
@ResponseStatus(HttpStatus.NOT_FOUND)
public class ChargeNotFoundException extends RuntimeException {

    public ChargeNotFoundException() {
        super("Charge not found");
    }
}
