package com.zettab.ahms.treatment;

/** A room where therapies are given. */
public record TherapyRoomView(long id, String name, String roomType, boolean active, long version) {
}
