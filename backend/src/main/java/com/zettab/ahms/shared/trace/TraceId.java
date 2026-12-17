package com.zettab.ahms.shared.trace;

import java.util.UUID;
import org.slf4j.MDC;

/** The id that ties one request's log lines to the error body the client sees. */
public final class TraceId {

    public static final String MDC_KEY = "traceId";

    private TraceId() { }

    public static String newId() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    public static String currentOrNew() {
        String current = MDC.get(MDC_KEY);
        return current != null ? current : newId();
    }
}
