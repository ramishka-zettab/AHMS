package com.zettab.ahms.billing.price;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

@ResponseStatus(HttpStatus.CONFLICT)
public class PriceConflictException extends RuntimeException {

    PriceConflictException(String message) {
        super(message);
    }
}
