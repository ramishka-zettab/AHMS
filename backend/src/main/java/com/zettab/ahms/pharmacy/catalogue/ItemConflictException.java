package com.zettab.ahms.pharmacy.catalogue;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** Someone else changed the medicine, or took its name, since the caller read it. */
@ResponseStatus(HttpStatus.CONFLICT)
public class ItemConflictException extends RuntimeException {

    public ItemConflictException() {
        super("Medicine changed by someone else");
    }
}
