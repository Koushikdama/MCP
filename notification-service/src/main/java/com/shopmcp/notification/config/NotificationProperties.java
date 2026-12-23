package com.shopmcp.notification.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("shopmcp.notification")
public record NotificationProperties(@NotNull Duration processingTimeout,
                                     @Positive int emailConcurrency,
                                     @Valid @NotNull Retention retention) {

    public record Retention(@NotBlank String cron,
                            @NotBlank String zone,
                            @Positive int readNotificationDays,
                            @Positive int emailLogDays,
                            @Positive int deleteBatchSize) {
    }
}
