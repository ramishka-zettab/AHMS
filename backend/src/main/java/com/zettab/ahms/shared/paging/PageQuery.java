package com.zettab.ahms.shared.paging;

/** Which page a client asks for. Pages start at 0. */
public record PageQuery(int page, int size) {

    public static final int DEFAULT_SIZE = 20;
    public static final int MAX_SIZE = 100;

    public PageQuery {
        if (page < 0) {
            throw new IllegalArgumentException("page must be 0 or more");
        }
        if (size < 1) {
            throw new IllegalArgumentException("size must be 1 or more");
        }
    }

    /** Fills in defaults for missing values and caps the size at {@link #MAX_SIZE}. */
    public static PageQuery of(Integer page, Integer size) {
        int requestedSize = size == null ? DEFAULT_SIZE : size;
        if (requestedSize < 1) {
            throw new IllegalArgumentException("size must be 1 or more");
        }
        return new PageQuery(page == null ? 0 : page, Math.min(requestedSize, MAX_SIZE));
    }
}
