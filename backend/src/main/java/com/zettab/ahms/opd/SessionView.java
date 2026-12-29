package com.zettab.ahms.opd;

import java.time.LocalTime;

/** One weekly session. */
public record SessionView(long id, LocalTime start, LocalTime end) {
}
