package com.zettab.ahms.opd;

/** @param toMove booked appointments inside the leave that somebody has to move */
public record LeaveResult(long id, int toMove) {
}
