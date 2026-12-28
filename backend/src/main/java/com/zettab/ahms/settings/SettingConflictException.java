package com.zettab.ahms.settings;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** The setting changed since the caller read it, or nothing is waiting for a decision. */
@ResponseStatus(HttpStatus.CONFLICT)
public class SettingConflictException extends RuntimeException {

    public SettingConflictException() {
        super("Setting changed or nothing waiting");
    }
}
