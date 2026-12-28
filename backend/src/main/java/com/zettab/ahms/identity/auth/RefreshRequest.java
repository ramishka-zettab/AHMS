package com.zettab.ahms.identity.auth;

/** For refresh and sign-out. A missing token is handled like an unknown one. */
record RefreshRequest(String refreshToken) {

    @Override
    public String toString() {
        return "RefreshRequest[]";
    }
}
