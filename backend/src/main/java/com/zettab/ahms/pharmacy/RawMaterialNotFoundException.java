package com.zettab.ahms.pharmacy;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

@ResponseStatus(HttpStatus.NOT_FOUND)
public class RawMaterialNotFoundException extends RuntimeException {

    RawMaterialNotFoundException() {
        super("No such raw material");
    }
}
