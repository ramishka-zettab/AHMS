package com.zettab.ahms.shared.paging;

import java.util.List;

/** One page of results plus the totals a client needs to build page links. */
public record PageResult<T>(List<T> items, int page, int size, long totalItems, int totalPages) {

    public static <T> PageResult<T> of(List<T> items, PageQuery query, long totalItems) {
        int totalPages = (int) ((totalItems + query.size() - 1) / query.size());
        return new PageResult<>(List.copyOf(items), query.page(), query.size(), totalItems, totalPages);
    }
}
