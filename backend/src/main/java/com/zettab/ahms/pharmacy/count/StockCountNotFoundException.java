package com.zettab.ahms.pharmacy.count;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

@ResponseStatus(HttpStatus.NOT_FOUND)
public class StockCountNotFoundException extends RuntimeException {

    StockCountNotFoundException() {
        super("no such stock count");
    }
}
