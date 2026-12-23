package com.shopmcp.notification.service;

public record PushOutcome(int sent, int failed) {

    public static PushOutcome none() {
        return new PushOutcome(0, 0);
    }

    public PushOutcome plus(PushOutcome other) {
        return new PushOutcome(sent + other.sent, failed + other.failed);
    }
}
