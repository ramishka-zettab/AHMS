package com.zettab.ahms.identity;

/** One entry of the permission catalogue. */
public record PermissionView(String key, String description, String area, boolean limitable) {
}
