package com.shopmcp.notification.client.push;

import java.util.List;
import java.util.Map;

public record PushMessage(List<String> tokens, String title, String body, Map<String, String> data) {

    public PushMessage {
        tokens = List.copyOf(tokens);
        data = Map.copyOf(data);
    }
}
