package dev.growth.trading.common;

import org.slf4j.MDC;

public final class TraceContext {
    private TraceContext() { }

    public static String current() {
        String id = MDC.get("traceId");
        return id == null ? "" : id;
    }
}