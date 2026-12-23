package com.shopmcp.notification.config;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("shopmcp.push")
public record PushProperties(@NotBlank @Pattern(regexp = SENDERS, message = SENDERS_MESSAGE) String sender,
                             @Positive int maxDevicesPerUser,
                             @Positive int staleDeviceDays,
                             @Positive int concurrency) {

    public static final String SENDERS = "^(fcm|mock)$";
    public static final String SENDERS_MESSAGE = "must be fcm or mock";
}
