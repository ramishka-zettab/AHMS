package com.zettab.ahms.pharmacy;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** The transfer is not in the state the action needs, was changed by someone else, or the stock is not there. */
@ResponseStatus(HttpStatus.CONFLICT)
public class TransferConflictException extends RuntimeException {

    TransferConflictException(String reason) {
        super(reason);
    }
}
