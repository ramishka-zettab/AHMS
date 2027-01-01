package com.zettab.ahms.pharmacy.count;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** The count is not in the state the action needs, was changed by someone else, or the stock moved. */
@ResponseStatus(HttpStatus.CONFLICT)
public class StockCountConflictException extends RuntimeException {

    StockCountConflictException(String reason) {
        super(reason);
    }
}
