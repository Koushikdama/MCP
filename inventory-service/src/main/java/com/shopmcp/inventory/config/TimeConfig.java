package com.shopmcp.inventory.config;

import java.time.Clock;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class TimeConfig {

    private static final Duration CLOCK_PRECISION = Duration.ofMillis(1);

    @Bean
    Clock clock() {
        return Clock.tick(Clock.systemUTC(), CLOCK_PRECISION);
    }
}
