package com.shopmcp.notification.exception;

public final class ProblemProperties {

    public static final String CODE = "code";
    public static final String CORRELATION_ID = "correlationId";
    public static final String TRACE_ID = "traceId";
    public static final String TIMESTAMP = "timestamp";
    public static final String ERRORS = "errors";
    public static final String TYPE_BASE_URI = "https://shopmcp.dev/errors/";

    private ProblemProperties() {
    }
}
