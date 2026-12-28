package com.zettab.ahms.opd;

import java.util.List;

public record QueueBoard(List<QueueRoom> rooms, List<BookedEntry> booked) {
}
