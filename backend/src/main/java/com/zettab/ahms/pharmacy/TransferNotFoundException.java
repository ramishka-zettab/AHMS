package com.zettab.ahms.pharmacy;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** No such transfer, or one the caller may not see. */
@ResponseStatus(HttpStatus.NOT_FOUND)
public class TransferNotFoundException extends RuntimeException {

    public TransferNotFoundException() {
        super("Transfer not found");
    }
}
