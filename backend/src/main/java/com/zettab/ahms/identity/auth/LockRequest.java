package com.zettab.ahms.identity.auth;

/** The session to lock; {@code waitingRoom} keeps the waiting-room screen readable (AHMS-257). */
record LockRequest(String refreshToken, Boolean waitingRoom) {

    @Override
    public String toString() {
        return "LockRequest[]";
    }
}
