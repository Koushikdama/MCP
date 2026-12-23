package com.shopmcp.notification.client.push;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

@Component
@ConditionalOnExpression("'${shopmcp.push.sender:mock}' != 'fcm'")
public class MockPushSender implements PushSender {

    private static final Logger log = LoggerFactory.getLogger(MockPushSender.class);

    @Override
    public Mono<PushSendResult> send(PushMessage message) {
        return Mono.fromSupplier(() -> {
            log.atInfo().setMessage("Mock push sent")
                    .addKeyValue("devices", message.tokens().size())
                    .addKeyValue("title", message.title())
                    .log();
            return PushSendResult.allSent(message.tokens().size());
        });
    }
}
