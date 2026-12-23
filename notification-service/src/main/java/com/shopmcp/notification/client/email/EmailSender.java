package com.shopmcp.notification.client.email;

import reactor.core.publisher.Mono;

public interface EmailSender {

    Mono<EmailSendResult> send(EmailMessage message);
}
