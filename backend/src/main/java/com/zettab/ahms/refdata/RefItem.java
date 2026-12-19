package com.zettab.ahms.refdata;

/** One choice in a list. {@code code} is permanent: other tables store it. */
public record RefItem(String code, RefLabels labels, int sortOrder, boolean active) {
}
