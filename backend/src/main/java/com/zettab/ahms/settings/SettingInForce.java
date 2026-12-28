package com.zettab.ahms.settings;

/** A value in force, as every module sees it. A value waiting for approval is never here. {@code value} may be null. */
public record SettingInForce(String key, String type, String value, String unit) {
}
