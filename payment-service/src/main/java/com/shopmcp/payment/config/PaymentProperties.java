package com.shopmcp.payment.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("shopmcp.payment")
public record PaymentProperties(
        @DefaultValue("mock") String provider,
        @DefaultValue Mock mock) {

    public record Mock(
            @DefaultValue("300ms") Duration latency,
            @DefaultValue("6s") Duration slowLatency) {
    }
}
