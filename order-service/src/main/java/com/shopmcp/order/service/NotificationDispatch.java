package com.shopmcp.order.service;

import com.shopmcp.order.client.NotificationClient;
import com.shopmcp.order.client.dto.NotificationRequestDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;

final class NotificationDispatch {

    private static final Logger log = LoggerFactory.getLogger(NotificationDispatch.class);

    private NotificationDispatch() {
    }

    static void send(NotificationClient client, NotificationRequestDto request) {
        Mono.defer(() -> client.send(request))
                .onErrorResume(error -> {
                    log.atWarn().setMessage("Notification failed")
                            .addKeyValue("type", request.type())
                            .addKeyValue("referenceType", request.referenceType())
                            .addKeyValue("referenceId", request.referenceId())
                            .addKeyValue("error", error.getMessage())
                            .log();
                    return Mono.empty();
                })
                .subscribe();
    }
}
