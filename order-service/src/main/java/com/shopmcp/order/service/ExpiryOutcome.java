package com.shopmcp.order.service;

import java.util.Locale;

public enum ExpiryOutcome {

    CANCELLED,
    RECOVERED_CONFIRMED,
    RECOVERED_REFUNDED,
    SKIPPED_COMMITTED,
    SKIPPED_UNAVAILABLE,
    SKIPPED_LOST_RACE,
    FAILED;

    public String tag() {
        return name().toLowerCase(Locale.ROOT);
    }
}
