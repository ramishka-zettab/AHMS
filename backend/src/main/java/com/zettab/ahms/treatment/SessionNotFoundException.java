package com.zettab.ahms.treatment;


import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** No therapy session has the id. */
@ResponseStatus(HttpStatus.NOT_FOUND)
public class SessionNotFoundException extends RuntimeException {

    SessionNotFoundException() {
        super("No such session");
    }
}
