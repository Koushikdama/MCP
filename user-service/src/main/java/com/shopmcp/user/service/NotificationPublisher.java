package com.shopmcp.user.service;

import com.shopmcp.user.client.NotificationClient;
import com.shopmcp.user.client.dto.NotificationRequestDto;
import com.shopmcp.user.entity.User;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

@Component
public class NotificationPublisher {

    private static final Logger log = LoggerFactory.getLogger(NotificationPublisher.class);
    private static final String RECIPIENT_USER = "USER";
    private static final String TYPE_WELCOME = "WELCOME";
    private static final String REFERENCE_USER = "USER";
    private static final List<String> CHANNELS = List.of("IN_APP", "EMAIL");
    private static final String WELCOME_TITLE = "Welcome to ShopMCP, %s!";
    private static final String WELCOME_MESSAGE =
            "Your account is ready. Start exploring products from sellers across India.";

    private final NotificationClient notificationClient;

    public NotificationPublisher(NotificationClient notificationClient) {
        this.notificationClient = notificationClient;
    }

    public Mono<Void> welcome(User user) {
        NotificationRequestDto request = new NotificationRequestDto(RECIPIENT_USER, user.id(), TYPE_WELCOME,
                WELCOME_TITLE.formatted(user.firstName()), WELCOME_MESSAGE, CHANNELS, REFERENCE_USER, user.id());
        return Mono.deferContextual(context -> {
            notificationClient.send(request)
                    .contextWrite(context)
                    .onErrorResume(error -> {
                        log.atWarn().setMessage("Welcome notification failed")
                                .addKeyValue("userId", user.id())
                                .addKeyValue("error", error.toString())
                                .log();
                        return Mono.empty();
                    })
                    .subscribe();
            return Mono.empty();
        });
    }
}
