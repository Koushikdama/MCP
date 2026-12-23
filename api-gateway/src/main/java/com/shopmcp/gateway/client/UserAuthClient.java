package com.shopmcp.gateway.client;

import com.shopmcp.gateway.client.dto.DownstreamProblem;
import com.shopmcp.gateway.client.dto.FederatedSessionRequest;
import com.shopmcp.gateway.client.dto.FederatedSessionResponse;
import com.shopmcp.gateway.client.dto.SessionRequest;
import com.shopmcp.gateway.client.dto.SessionResponse;
import com.shopmcp.gateway.client.dto.SessionStatusResponse;
import com.shopmcp.gateway.config.FirebaseAuthProperties;
import com.shopmcp.gateway.config.GatewayProperties;
import com.shopmcp.gateway.dto.request.SignupRequest;
import com.shopmcp.gateway.dto.response.AccountResponse;
import com.shopmcp.gateway.exception.ErrorCode;
import com.shopmcp.gateway.exception.ProblemProperties;
import com.shopmcp.gateway.exception.ShopException;
import io.netty.channel.ChannelOption;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClient;

@Component
public class UserAuthClient {

    public static final String SERVICE_NAME = "user-service";
    private static final int CONNECT_TIMEOUT_MILLIS = 1_000;
    private static final String ACCOUNTS_PATH = "/internal/auth/accounts";
    private static final String SESSIONS_PATH = "/internal/auth/sessions";
    private static final String FEDERATED_SESSIONS_PATH = "/internal/auth/federated-sessions";
    private static final String REVOCATIONS_PATH = "/internal/auth/users/{userId}/revocations";
    private static final String SESSION_STATUS_PATH = "/internal/auth/users/{userId}/session-status";

    private final WebClient userService;
    private final FirebaseAuthProperties properties;

    public UserAuthClient(ObjectProvider<WebClient.Builder> builder, GatewayProperties gatewayProperties,
                          FirebaseAuthProperties properties) {
        this.userService = builder.getIfAvailable(WebClient::builder).clone()
                .clientConnector(new ReactorClientHttpConnector(HttpClient.create()
                        .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, CONNECT_TIMEOUT_MILLIS)
                        .responseTimeout(properties.timeout())))
                .baseUrl(gatewayProperties.services().userService())
                .build();
        this.properties = properties;
    }

    public Mono<AccountResponse> createAccount(SignupRequest request) {
        Mono<AccountResponse> call = userService.post()
                .uri(ACCOUNTS_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(request)
                .retrieve()
                .onStatus(HttpStatusCode::isError, UserAuthClient::problem)
                .bodyToMono(AccountResponse.class);
        return DownstreamErrors.guard(SERVICE_NAME, call, properties.timeout());
    }

    public Mono<SessionResponse> establishSession(String userId, boolean signIn) {
        Mono<SessionResponse> call = userService.post()
                .uri(SESSIONS_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new SessionRequest(userId, signIn))
                .retrieve()
                .onStatus(HttpStatusCode::isError, UserAuthClient::problem)
                .bodyToMono(SessionResponse.class);
        return DownstreamErrors.guard(SERVICE_NAME, call, properties.timeout());
    }

    public Mono<FederatedSessionResponse> federatedSession(FederatedSessionRequest request) {
        Mono<FederatedSessionResponse> call = userService.post()
                .uri(FEDERATED_SESSIONS_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(request)
                .retrieve()
                .onStatus(HttpStatusCode::isError, UserAuthClient::problem)
                .bodyToMono(FederatedSessionResponse.class);
        return DownstreamErrors.guard(SERVICE_NAME, call, properties.timeout());
    }

    public Mono<SessionStatusResponse> sessionStatus(String userId) {
        Mono<SessionStatusResponse> call = userService.get()
                .uri(SESSION_STATUS_PATH, userId)
                .retrieve()
                .onStatus(HttpStatusCode::isError, UserAuthClient::problem)
                .bodyToMono(SessionStatusResponse.class);
        return DownstreamErrors.guard(SERVICE_NAME, call, properties.timeout());
    }

    public Mono<Void> revokeSessions(String userId) {
        Mono<Void> call = userService.post()
                .uri(REVOCATIONS_PATH, userId)
                .retrieve()
                .onStatus(HttpStatusCode::isError, UserAuthClient::problem)
                .toBodilessEntity()
                .then();
        return DownstreamErrors.guard(SERVICE_NAME, call, properties.timeout());
    }

    private static Mono<ShopException> problem(ClientResponse response) {
        HttpStatus status = HttpStatus.resolve(response.statusCode().value());
        if (status == null || status.is5xxServerError() || status == HttpStatus.UNAUTHORIZED) {
            return response.releaseBody().thenReturn(new ShopException(ErrorCode.DOWNSTREAM_UNAVAILABLE,
                    SERVICE_NAME + " could not complete the request."));
        }
        return response.bodyToMono(DownstreamProblem.class)
                .filter(body -> body.code() != null)
                .map(body -> new ShopException(body.code(), status, body.title(), body.detail(),
                        body.errors().isEmpty() ? Map.of() : Map.of(ProblemProperties.ERRORS, body.errors())))
                .onErrorResume(error -> Mono.empty())
                .defaultIfEmpty(new ShopException(ErrorCode.DOWNSTREAM_UNAVAILABLE,
                        SERVICE_NAME + " returned an unexpected response."));
    }
}
