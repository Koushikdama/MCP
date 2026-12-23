package com.shopmcp.notification.client.email;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

@Component
@ConditionalOnProperty(prefix = "shopmcp.email", name = "sender", havingValue = "mock", matchIfMissing = true)
public class MockEmailSender implements EmailSender {

    public static final String MISSING_ADDRESS = "EMAIL_ADDRESS_MISSING";
    private static final Logger log = LoggerFactory.getLogger(MockEmailSender.class);

    @Override
    public Mono<EmailSendResult> send(EmailMessage message) {
        return Mono.fromSupplier(() -> {
            if (message.to() == null || message.to().isBlank()) {
                return EmailSendResult.failed(MISSING_ADDRESS);
            }
            log.atInfo().setMessage("Mock email sent")
                    .addKeyValue("to", EmailMasker.mask(message.to()))
                    .addKeyValue("subject", message.subject())
                    .log();
            return EmailSendResult.sentMock();
        });
    }
}
