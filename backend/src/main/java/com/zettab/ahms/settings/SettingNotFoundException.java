package com.zettab.ahms.settings;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** No setting of the kind asked for has this key. */
@ResponseStatus(HttpStatus.NOT_FOUND)
public class SettingNotFoundException extends RuntimeException {

    public SettingNotFoundException() {
        super("Setting not found");
    }
}
