package com.shopmcp.product.config;

import io.netty.channel.ChannelOption;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.netty.http.client.HttpClient;

@Configuration(proxyBeanMethods = false)
public class GithubClientConfig {

    public static final String GITHUB_WEB_CLIENT = "githubWebClient";
    private static final String ACCEPT = "application/vnd.github+json";
    private static final String API_VERSION_HEADER = "X-GitHub-Api-Version";
    private static final String API_VERSION = "2022-11-28";
    private static final String USER_AGENT = "shopmcp-product-service";
    private static final String BEARER_PREFIX = "Bearer ";
    private static final int CONNECT_TIMEOUT_MILLIS = 2_000;

    @Bean
    @Qualifier(GITHUB_WEB_CLIENT)
    WebClient githubWebClient(ObjectProvider<WebClient.Builder> builders, GithubStorageProperties properties) {
        return create(builders.getIfAvailable(WebClient::builder), properties);
    }

    public static WebClient create(WebClient.Builder builder, GithubStorageProperties properties) {
        HttpClient httpClient = HttpClient.create()
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, CONNECT_TIMEOUT_MILLIS)
                .responseTimeout(properties.timeout());
        WebClient.Builder github = builder.clone()
                .baseUrl(properties.apiBaseUrl())
                .clientConnector(new ReactorClientHttpConnector(httpClient))
                .defaultHeader(HttpHeaders.ACCEPT, ACCEPT)
                .defaultHeader(API_VERSION_HEADER, API_VERSION)
                .defaultHeader(HttpHeaders.USER_AGENT, USER_AGENT);
        if (properties.hasToken()) {
            github.defaultHeader(HttpHeaders.AUTHORIZATION, BEARER_PREFIX + properties.token());
        }
        return github.build();
    }
}
