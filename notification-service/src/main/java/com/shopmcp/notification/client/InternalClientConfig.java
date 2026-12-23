package com.shopmcp.notification.client;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.reactive.function.client.WebClient;

@Configuration(proxyBeanMethods = false)
public class InternalClientConfig {

    @Bean
    InternalWebClientFactory internalWebClientFactory(ObjectProvider<WebClient.Builder> builder) {
        return new InternalWebClientFactory(builder.getIfAvailable(WebClient::builder));
    }

    @Bean
    DownstreamGuard downstreamGuard() {
        return new DownstreamGuard();
    }
}
