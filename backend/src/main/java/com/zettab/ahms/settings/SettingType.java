package com.zettab.ahms.settings;

/** How the text of a setting is read and checked. The same names as the database constraint. */
enum SettingType {
    TEXT, EMAIL, INTEGER, DECIMAL, CHOICE, TIME_LIST, DOCUMENT
}
