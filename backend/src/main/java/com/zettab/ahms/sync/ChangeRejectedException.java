package com.zettab.ahms.sync;

/**
 * A module rule refused an uploaded change. The change is recorded as rejected under {@link #code()} and later
 * changes from the device go on. The message never holds the payload or any personal data.
 */
public class ChangeRejectedException extends RuntimeException {

    private final String code;

    public ChangeRejectedException(String code) {
        super(code);
        this.code = code;
    }

    /** A stable upper-case code the client can act on, for example {@code BED_ALREADY_TAKEN}. */
    public String code() {
        return code;
    }
}
