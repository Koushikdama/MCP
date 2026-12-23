package com.shopmcp.notification.client.push;

import java.util.List;

public record PushSendResult(int sent, int failed, List<String> invalidTokens) {

    public PushSendResult {
        invalidTokens = List.copyOf(invalidTokens);
    }

    public static PushSendResult allSent(int count) {
        return new PushSendResult(count, 0, List.of());
    }
}
