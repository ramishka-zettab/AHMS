package com.zettab.ahms.opd;

import java.util.List;

/** What the waiting-room screen shows for one doctor: token numbers only, never who holds them. */
public record DisplayRoom(long doctorId, String room, String title, String current, List<String> next) {
}
