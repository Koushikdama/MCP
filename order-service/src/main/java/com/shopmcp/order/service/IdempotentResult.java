package com.shopmcp.order.service;

public record IdempotentResult(int status, Object body, String resourceId, boolean replayed) {

    public static final int CREATED = 201;
    public static final int OK = 200;
    private static final int FIRST_ERROR_STATUS = 400;

    public static IdempotentResult created(Object body, String resourceId) {
        return new IdempotentResult(CREATED, body, resourceId, false);
    }

    public static IdempotentResult ok(Object body, String resourceId) {
        return new IdempotentResult(OK, body, resourceId, false);
    }

    public static IdempotentResult replay(int status, Object body, String resourceId) {
        return new IdempotentResult(status, body, resourceId, true);
    }

    public boolean isProblem() {
        return status >= FIRST_ERROR_STATUS;
    }
}
