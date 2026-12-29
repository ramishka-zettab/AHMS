package com.zettab.ahms.pharmacy.stock;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** No item has this id, or the location has never had a batch of it. */
@ResponseStatus(HttpStatus.NOT_FOUND)
public class StockItemNotFoundException extends RuntimeException {

    public StockItemNotFoundException() {
        super("Stock item not found");
    }
}
