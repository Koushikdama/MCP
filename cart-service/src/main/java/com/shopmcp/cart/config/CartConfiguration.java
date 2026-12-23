package com.shopmcp.cart.config;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class CartConfiguration {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
