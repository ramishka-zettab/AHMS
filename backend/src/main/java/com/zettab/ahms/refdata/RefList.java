package com.zettab.ahms.refdata;

import java.util.List;

/** A lookup list and its items in display order. */
public record RefList(String key, String name, List<RefItem> items) {

    RefList activeOnly() {
        return new RefList(key, name, items.stream().filter(RefItem::active).toList());
    }
}
