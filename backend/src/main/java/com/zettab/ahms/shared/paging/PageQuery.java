package com.zettab.ahms.shared.paging;

import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import java.util.ArrayList;
import java.util.List;

/**
 * Which page a client asks for. Pages start at 0.
 * Controllers take {@code Integer page, Integer size} parameters and call {@link #of}; binding this record
 * directly would skip the defaults.
 */
public record PageQuery(int page, int size) {

    public static final int DEFAULT_SIZE = 20;
    public static final int MAX_SIZE = 100;

    public PageQuery {
        check(page, size);
        size = Math.min(size, MAX_SIZE);
    }

    /** Throws once, naming every bad parameter. */
    private static void check(int page, int size) {
        List<FieldIssue> issues = new ArrayList<>();
        if (page < 0) {
            issues.add(FieldIssue.of("page", "Min"));
        }
        if (size < 1) {
            issues.add(FieldIssue.of("size", "Min"));
        }
        if (!issues.isEmpty()) {
            throw new InvalidInputException(issues);
        }
    }

    /** Fills in defaults for missing values and caps the size at {@link #MAX_SIZE}. */
    public static PageQuery of(Integer page, Integer size) {
        int requestedPage = page == null ? 0 : page;
        int requestedSize = size == null ? DEFAULT_SIZE : size;
        check(requestedPage, requestedSize);
        return new PageQuery(requestedPage, requestedSize);
    }
}
