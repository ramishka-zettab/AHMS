package com.zettab.ahms.shared.paging;

import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import java.util.List;

/** Which page a client asks for. Pages start at 0. */
public record PageQuery(int page, int size) {

    public static final int DEFAULT_SIZE = 20;
    public static final int MAX_SIZE = 100;

    public PageQuery {
        if (page < 0) {
            throw invalid("page");
        }
        if (size < 1) {
            throw invalid("size");
        }
        size = Math.min(size, MAX_SIZE);
    }

    private static InvalidInputException invalid(String field) {
        return new InvalidInputException(List.of(FieldIssue.of(field, "Min")));
    }

    /** Fills in defaults for missing values and caps the size at {@link #MAX_SIZE}. */
    public static PageQuery of(Integer page, Integer size) {
        int requestedSize = size == null ? DEFAULT_SIZE : size;
        if (requestedSize < 1) {
            throw invalid("size");
        }
        return new PageQuery(page == null ? 0 : page, Math.min(requestedSize, MAX_SIZE));
    }
}
