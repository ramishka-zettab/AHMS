package com.zettab.ahms.patient;

/** Whether a code is an active item of a reference list. An interface so the validator needs no database. */
interface RefCodes {

    boolean isActive(String listKey, String code);
}
