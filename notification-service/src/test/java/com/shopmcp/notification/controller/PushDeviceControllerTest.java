package com.shopmcp.notification.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shopmcp.notification.client.InternalClientConfig;
import com.shopmcp.notification.config.WebSupportConfig;
import com.shopmcp.notification.dto.request.RegisterDeviceRequest;
import com.shopmcp.notification.dto.response.PushDeviceResponse;
import com.shopmcp.notification.entity.PushPlatform;
import com.shopmcp.notification.exception.PushDeviceNotFoundException;
import com.shopmcp.notification.security.GatewayTestHeaders;
import com.shopmcp.notification.security.SecurityConfig;
import com.shopmcp.notification.security.SecuritySupportConfig;
import com.shopmcp.notification.service.DeviceRegistration;
import com.shopmcp.notification.service.PushDeviceService;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webflux.test.autoconfigure.WebFluxTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;

@WebFluxTest(controllers = PushDeviceController.class)
@Import({WebSupportConfig.class, SecuritySupportConfig.class, InternalClientConfig.class, SecurityConfig.class})
class PushDeviceControllerTest {

    private static final String USER_ID = "3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22";
    private static final String TOKEN = "fcm-token:APA91b-phone_1";
    private static final String DEVICE_ID = "a".repeat(64);
    private static final Instant NOW = Instant.parse("2026-10-14T10:16:03Z");
    private static final PushDeviceResponse DEVICE = new PushDeviceResponse(DEVICE_ID, PushPlatform.ANDROID, NOW,
            NOW);

    @Autowired
    private WebTestClient webTestClient;

    @MockitoBean
    private PushDeviceService pushDeviceService;

    @Test
    void newDeviceIsCreated() {
        when(pushDeviceService.register(USER_ID, new RegisterDeviceRequest(TOKEN, PushPlatform.ANDROID)))
                .thenReturn(Mono.just(new DeviceRegistration(DEVICE, true)));

        register(Map.of("token", TOKEN, "platform", "ANDROID"))
                .expectStatus().isCreated()
                .expectBody()
                .jsonPath("$.id").isEqualTo(DEVICE_ID)
                .jsonPath("$.platform").isEqualTo("ANDROID")
                .jsonPath("$.token").doesNotExist();
    }

    @Test
    void knownDeviceIsOk() {
        when(pushDeviceService.register(USER_ID, new RegisterDeviceRequest(TOKEN, PushPlatform.ANDROID)))
                .thenReturn(Mono.just(new DeviceRegistration(DEVICE, false)));

        register(Map.of("token", TOKEN, "platform", "ANDROID"))
                .expectStatus().isOk();
    }

    @Test
    void unknownPlatformIsRejected() {
        register(Map.of("token", TOKEN, "platform", "FAX"))
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("VALIDATION_FAILED");

        verify(pushDeviceService, never()).register(anyString(), any());
    }

    @Test
    void malformedTokenIsRejected() {
        register(Map.of("token", "not a token!", "platform", "WEB"))
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void registerWithoutUserIsUnauthorized() {
        webTestClient.post().uri("/api/notifications/devices")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("token", TOKEN, "platform", "ANDROID"))
                .exchange()
                .expectStatus().isUnauthorized()
                .expectBody().jsonPath("$.code").isEqualTo("UNAUTHORIZED");
    }

    @Test
    void listReturnsCallersDevices() {
        when(pushDeviceService.list(USER_ID)).thenReturn(Mono.just(List.of(DEVICE)));

        webTestClient.get().uri("/api/notifications/devices")
                .headers(user())
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.length()").isEqualTo(1)
                .jsonPath("$[0].id").isEqualTo(DEVICE_ID)
                .jsonPath("$[0].lastSeenAt").isEqualTo("2026-10-14T10:16:03Z");
    }

    @Test
    void removeReturnsNoContent() {
        when(pushDeviceService.remove(USER_ID, DEVICE_ID)).thenReturn(Mono.empty());

        webTestClient.delete().uri("/api/notifications/devices/{id}", DEVICE_ID)
                .headers(user())
                .exchange()
                .expectStatus().isNoContent();
    }

    @Test
    void removeUnknownDeviceIsNotFound() {
        when(pushDeviceService.remove(USER_ID, DEVICE_ID))
                .thenReturn(Mono.error(new PushDeviceNotFoundException(DEVICE_ID)));

        webTestClient.delete().uri("/api/notifications/devices/{id}", DEVICE_ID)
                .headers(user())
                .exchange()
                .expectStatus().isNotFound()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody().jsonPath("$.code").isEqualTo("DEVICE_NOT_FOUND");
    }

    @Test
    void removeRejectsMalformedDeviceId() {
        webTestClient.delete().uri("/api/notifications/devices/{id}", "not-a-device")
                .headers(user())
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("VALIDATION_FAILED");
    }

    private WebTestClient.ResponseSpec register(Map<String, String> body) {
        return webTestClient.post().uri("/api/notifications/devices")
                .headers(user())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange();
    }

    private static Consumer<HttpHeaders> user() {
        return GatewayTestHeaders.user(USER_ID, "USER");
    }
}
