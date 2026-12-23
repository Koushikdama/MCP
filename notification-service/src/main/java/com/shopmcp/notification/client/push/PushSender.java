package com.shopmcp.notification.client.push;

import reactor.core.publisher.Mono;

public interface PushSender {

    Mono<PushSendResult> send(PushMessage message);
}
