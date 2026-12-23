package com.shopmcp.notification.service;

public record DispatchResult(int recipients, int stored, int emailsSent, int emailsFailed, int pushSent,
                             int pushFailed) {

    public static DispatchResult unresolved() {
        return new DispatchResult(0, 0, 0, 0, 0, 0);
    }
}
