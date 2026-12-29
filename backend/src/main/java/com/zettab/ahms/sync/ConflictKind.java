package com.zettab.ahms.sync;

/** What clashed. Money and stock are never merged: they are corrected with a new transaction. */
public enum ConflictKind {
    RECORD("VERSION_CONFLICT"),
    STOCK("STOCK_SHORTFALL"),
    MONEY("MONEY_CONFLICT");

    private final String code;

    ConflictKind(String code) {
        this.code = code;
    }

    /** The code the upload answers with for a clash of this kind. */
    public String code() {
        return code;
    }
}
