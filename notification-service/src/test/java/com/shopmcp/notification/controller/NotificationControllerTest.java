package com.shopmcp.notification.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shopmcp.notification.client.InternalClientConfig;
import com.shopmcp.notification.config.WebSupportConfig;
import com.shopmcp.notification.dto.response.MarkAllReadResponse;
import com.shopmcp.notification.dto.response.NotificationResponse;
import com.shopmcp.notification.dto.response.PageResponse;
import com.shopmcp.notification.dto.response.UnreadCountResponse;
import com.shopmcp.notification.entity.NotificationType;
import com.shopmcp.notification.exception.NotificationNotFoundException;
import com.shopmcp.notification.security.GatewayTestHeaders;
import com.shopmcp.notification.security.SecurityConfig;
import com.shopmcp.notification.security.SecuritySupportConfig;
import com.shopmcp.notification.service.NotificationDispatchService;
import com.shopmcp.notification.service.NotificationService;
import com.shopmcp.notification.web.PageQuery;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webflux.test.autoconfigure.WebFluxTest;
import org.springframework.context.annotation.Import;
import java.util.function.Consumer;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;

@WebFluxTest(controllers = {NotificationController.class, InternalNotificationController.class})
@Import({WebSupportConfig.class, SecuritySupportConfig.class, InternalClientConfig.class, SecurityConfig.class})
class NotificationControllerTest {

    private static final String USER_ID = "3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22";
    private static final String NOTIFICATION_ID = "6f1e2d3c-4b5a-4968-8776-5a4b3c2d1e0f";

    @Autowired
    private WebTestClient webTestClient;

    @MockitoBean
    private NotificationService notificationService;

    @MockitoBean
    private NotificationDispatchService dispatchService;

    @Test
    void listWithoutUserIsUnauthorized() {
        webTestClient.get().uri("/api/notifications")
                .exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody().jsonPath("$.code").isEqualTo("UNAUTHORIZED");
    }

    @Test
    void listUsesGatewayUserIdAndPaging() {
        when(notificationService.list(eq(USER_ID), eq(true), eq(PageQuery.of(0, 10))))
                .thenReturn(Mono.just(PageResponse.of(List.of(response(false)), 0, 10, 1)));

        webTestClient.get().uri("/api/notifications?unreadOnly=true&page=0&size=10")
                .headers(user())
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.content[0].id").isEqualTo(NOTIFICATION_ID)
                .jsonPath("$.content[0].read").isEqualTo(false)
                .jsonPath("$.content[0].readAt").doesNotExist()
                .jsonPath("$.content[0].createdAt").isEqualTo("2026-10-14T10:16:03.120Z")
                .jsonPath("$.totalElements").isEqualTo(1)
                .jsonPath("$.first").isEqualTo(true);
    }

    @Test
    void listDefaultsToFullInboxFirstPage() {
        when(notificationService.list(USER_ID, false, PageQuery.of(0, 20)))
                .thenReturn(Mono.just(PageResponse.of(List.of(), 0, 20, 0)));

        webTestClient.get().uri("/api/notifications")
                .headers(user())
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.size").isEqualTo(20);
    }

    @Test
    void listRejectsOversizedPage() {
        webTestClient.get().uri("/api/notifications?size=101")
                .headers(user())
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("VALIDATION_FAILED");

        verify(notificationService, never()).list(anyString(), anyBoolean(), any());
    }

    @Test
    void listRejectsNegativePage() {
        webTestClient.get().uri("/api/notifications?page=-1")
                .headers(user())
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void listRejectsNonBooleanUnreadOnly() {
        webTestClient.get().uri("/api/notifications?unreadOnly=maybe")
                .headers(user())
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void unreadCountForCaller() {
        when(notificationService.countUnread(USER_ID)).thenReturn(Mono.just(new UnreadCountResponse(3)));

        webTestClient.get().uri("/api/notifications/unread-count")
                .headers(user())
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.count").isEqualTo(3);
    }

    @Test
    void unreadCountWithoutUserIsUnauthorized() {
        webTestClient.get().uri("/api/notifications/unread-count")
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void markReadReturnsNotification() {
        when(notificationService.markRead(USER_ID, NOTIFICATION_ID)).thenReturn(Mono.just(response(true)));

        webTestClient.patch().uri("/api/notifications/{id}/read", NOTIFICATION_ID)
                .headers(user())
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.read").isEqualTo(true)
                .jsonPath("$.readAt").isEqualTo("2026-10-14T10:42:11.087Z");
    }

    @Test
    void markReadOfUnknownNotificationIsNotFound() {
        when(notificationService.markRead(USER_ID, NOTIFICATION_ID))
                .thenReturn(Mono.error(new NotificationNotFoundException(NOTIFICATION_ID)));

        webTestClient.patch().uri("/api/notifications/{id}/read", NOTIFICATION_ID)
                .headers(user())
                .exchange()
                .expectStatus().isNotFound()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody()
                .jsonPath("$.code").isEqualTo("NOTIFICATION_NOT_FOUND")
                .jsonPath("$.status").isEqualTo(404);
    }

    @Test
    void markReadRejectsNonUuid() {
        webTestClient.patch().uri("/api/notifications/{id}/read", "not-a-uuid")
                .headers(user())
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void markReadWithoutUserIsUnauthorized() {
        webTestClient.patch().uri("/api/notifications/{id}/read", NOTIFICATION_ID)
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void markAllReadForCaller() {
        when(notificationService.markAllRead(USER_ID)).thenReturn(Mono.just(new MarkAllReadResponse(3)));

        webTestClient.patch().uri("/api/notifications/read-all")
                .headers(user())
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.updated").isEqualTo(3);
    }

    private static Consumer<HttpHeaders> user() {
        return GatewayTestHeaders.user(USER_ID, "USER");
    }

    private static NotificationResponse response(boolean read) {
        return new NotificationResponse(NOTIFICATION_ID, NotificationType.ORDER_CONFIRMED, "Order confirmed",
                "Payment received.", "ORDER", "0b7e5c3a-9d1f-4e2b-8a6c-4f3e2d1c0b9a", read,
                read ? Instant.parse("2026-10-14T10:42:11.087Z") : null, Instant.parse("2026-10-14T10:16:03.120Z"));
    }
}
