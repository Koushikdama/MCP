package com.shopmcp.gateway.support;

import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.shopmcp.gateway.session.SessionGuard;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"shopmcp.gateway.rate-limits.auth-per-minute=1000",
                "shopmcp.gateway.firebase-auth.api-key=test-api-key",
                "shopmcp.gateway.google.client-id=" + GoogleStub.CLIENT_ID,
                "shopmcp.gateway.google.client-secret=test-google-secret",
                "shopmcp.gateway.google.authorization-uri=" + GoogleStub.AUTHORIZATION_URI,
                "shopmcp.gateway.google.redirect-uri=" + GoogleStub.REDIRECT_URI})
@AutoConfigureWebTestClient
@Import({AuthTestBase.StubJwtDecoder.class, AuthTestBase.TestClock.class})
public abstract class AuthTestBase {

    public static final String USER_TOKEN = "user-token";
    protected static final WireMockServer backend = startBackend();

    @Autowired
    protected WebTestClient webTestClient;

    @Autowired
    protected MutableClock clock;

    @Autowired
    private SessionGuard sessionGuard;

    @DynamicPropertySource
    static void backendUrls(DynamicPropertyRegistry registry) {
        registry.add("shopmcp.gateway.services.user-service", backend::baseUrl);
        registry.add("shopmcp.gateway.firebase-auth.identity-toolkit-url", backend::baseUrl);
        registry.add("shopmcp.gateway.firebase-auth.secure-token-url", backend::baseUrl);
        registry.add("shopmcp.gateway.google.token-uri", () -> backend.baseUrl() + GoogleStub.TOKEN_PATH);
        registry.add("shopmcp.gateway.google.jwk-set-uri", () -> backend.baseUrl() + GoogleStub.CERTS_PATH);
    }

    @BeforeEach
    void resetBackend() {
        backend.resetAll();
        clock.reset();
        sessionGuard.forget(AuthBackend.USER_ID);
        AuthBackend.sessionStatus(backend, 0, false);
    }

    private static WireMockServer startBackend() {
        WireMockServer server = new WireMockServer(wireMockConfig().dynamicPort());
        server.start();
        return server;
    }

    @TestConfiguration
    public static class TestClock {

        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock();
        }
    }

    @TestConfiguration
    public static class StubJwtDecoder {

        @Bean
        @Primary
        ReactiveJwtDecoder reactiveJwtDecoder() {
            return token -> USER_TOKEN.equals(token)
                    ? Mono.just(Jwt.withTokenValue(token).header("alg", "RS256").subject(AuthBackend.USER_ID)
                    .claim("email", AuthBackend.EMAIL).claim("roles", List.of("USER")).issuedAt(Instant.now())
                    .expiresAt(Instant.now().plusSeconds(3600)).build())
                    : Mono.error(new BadJwtException("Invalid token"));
        }
    }
}
