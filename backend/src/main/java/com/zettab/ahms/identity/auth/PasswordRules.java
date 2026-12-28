package com.zettab.ahms.identity.auth;

/** Length limits. The shortest password is a setting; these upper limits keep input sizes sane. */
final class PasswordRules {

    static final int MAX_PASSWORD = 200;
    static final int MAX_USERNAME = 100;

    private PasswordRules() {
    }

    static boolean tooLong(String password) {
        return password.length() > MAX_PASSWORD;
    }

    /** Counts characters (code points), spaces included. */
    static boolean tooShort(String password, int minimum) {
        return password.codePointCount(0, password.length()) < minimum;
    }
}
