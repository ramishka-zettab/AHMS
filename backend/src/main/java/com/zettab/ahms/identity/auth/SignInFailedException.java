package com.zettab.ahms.identity.auth;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** The one answer to every refused sign-in or refresh, so it says nothing about which usernames exist. */
@ResponseStatus(HttpStatus.UNAUTHORIZED)
class SignInFailedException extends RuntimeException {

    SignInFailedException() {
        super("Sign-in refused");
    }
}
