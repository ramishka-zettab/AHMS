package com.zettab.ahms.pharmacy.stock;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** No item has this id, or the location neither has had a batch of it nor keeps a reorder level for it. */
@ResponseStatus(HttpStatus.NOT_FOUND)
public class StockItemNotFoundException extends RuntimeException {

    public StockItemNotFoundException() {
        super("Stock item not found");
    }
}
