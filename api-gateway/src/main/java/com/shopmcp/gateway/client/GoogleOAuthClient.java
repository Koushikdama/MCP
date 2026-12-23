package com.shopmcp.gateway.client;

import com.shopmcp.gateway.client.dto.GoogleTokenResponse;
import com.shopmcp.gateway.config.GoogleProperties;
import com.shopmcp.gateway.exception.DownstreamUnavailableException;
import com.shopmcp.gateway.exception.ErrorCode;
import com.shopmcp.gateway.exception.ShopException;
import io.netty.channel.ChannelOption;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClient;

@Component
public class GoogleOAuthClient {

    public static final String SERVICE_NAME = "google";
    private static final int CONNECT_TIMEOUT_MILLIS = 1_000;

    private final WebClient google;
    private final GoogleProperties properties;

    public GoogleOAuthClient(ObjectProvider<WebClient.Builder> builder, GoogleProperties properties) {
        this.google = builder.getIfAvailable(WebClient::builder).clone()
                .clientConnector(new ReactorClientHttpConnector(HttpClient.create()
                        .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, CONNECT_TIMEOUT_MILLIS)
                        .responseTimeout(properties.timeout())))
                .build();
        this.properties = properties;
    }

    public Mono<String> exchangeCode(String code, String codeVerifier) {
        Mono<String> call = google.post()
                .uri(properties.tokenUri())
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(BodyInserters.fromFormData("grant_type", "authorization_code")
                        .with("code", code)
                        .with("redirect_uri", properties.redirectUri())
                        .with("client_id", properties.clientId())
                        .with("client_secret", properties.clientSecret())
                        .with("code_verifier", codeVerifier))
                .retrieve()
                .onStatus(HttpStatusCode::is4xxClientError, response -> response.releaseBody()
                        .thenReturn(new ShopException(ErrorCode.GOOGLE_SIGN_IN_FAILED,
                                "Google rejected the sign-in. Please try again.")))
                .onStatus(HttpStatusCode::is5xxServerError, response -> response.releaseBody()
                        .thenReturn(new DownstreamUnavailableException(SERVICE_NAME, null)))
                .bodyToMono(GoogleTokenResponse.class)
                .flatMap(response -> Mono.justOrEmpty(response.idToken()))
                .switchIfEmpty(Mono.error(() -> new ShopException(ErrorCode.GOOGLE_SIGN_IN_FAILED,
                        "Google did not return an identity token.")));
        return DownstreamErrors.guard(SERVICE_NAME, call, properties.timeout());
    }
}
