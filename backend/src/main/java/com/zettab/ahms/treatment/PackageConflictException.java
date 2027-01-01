package com.zettab.ahms.treatment;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** The state of a package or of a sold package does not allow the change. */
@ResponseStatus(HttpStatus.CONFLICT)
public class PackageConflictException extends RuntimeException {

    PackageConflictException(String reason) {
        super(reason);
    }
}
