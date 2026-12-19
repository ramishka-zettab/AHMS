package com.zettab.ahms.billing;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * The charge cannot be sent or reversed as asked: the key belongs to another source or another charge, or the
 * charge is already invoiced. Becomes a 409. The message names only the reason, never ids or amounts.
 */
@ResponseStatus(HttpStatus.CONFLICT)
public class ChargeConflictException extends RuntimeException {

    public ChargeConflictException(String message) {
        super(message);
    }
}
