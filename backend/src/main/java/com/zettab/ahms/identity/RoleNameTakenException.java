package com.zettab.ahms.identity;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

@ResponseStatus(HttpStatus.CONFLICT)
class RoleNameTakenException extends RuntimeException {

    RoleNameTakenException() {
        super("Another role has this name");
    }
}
