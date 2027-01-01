package com.zettab.ahms.treatment;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** No package, sold package or patient has the id or number. */
@ResponseStatus(HttpStatus.NOT_FOUND)
public class PackageNotFoundException extends RuntimeException {

    PackageNotFoundException() {
        super("No such package");
    }
}
