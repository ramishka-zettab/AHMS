package com.zettab.ahms.security;

import java.util.List;

/** A piece of a WHERE clause with its bound parameters. The text never contains a value, only {@code ?}. */
public record SqlFragment(String sql, List<Object> params) {

    public SqlFragment {
        params = List.copyOf(params);
    }
}
