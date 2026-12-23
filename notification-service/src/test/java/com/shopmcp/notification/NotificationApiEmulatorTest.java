package com.shopmcp.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.shopmcp.notification.dto.response.NotificationResponse;
import com.shopmcp.notification.dto.response.PageResponse;
import com.shopmcp.notification.dto.response.PushDeviceResponse;
import com.shopmcp.notification.security.GatewayTestHeaders;
import com.shopmcp.notification.util.Ids;
import java.time.Duration;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

@EnabledIfEnvironmentVariable(named = "FIRESTORE_EMULATOR_HOST", matches = ".+")
@SpringBootTest(properties = {
        "shopmcp.firebase.project-id=demo-notification-api-test",
        "shopmcp.services.user-service=http://127.0.0.1:1",
        "shopmcp.services.vendor-service=http://127.0.0.1:1"})
@AutoConfigureWebTestClient
class NotificationApiEmulatorTest {

    private static final Duration DELIVERY_TIMEOUT = Duration.ofSeconds(10);
    private static final ParameterizedTypeReference<PageResponse<NotificationResponse>> PAGE_TYPE =
            new ParameterizedTypeReference<>() {
            };

    @Autowired
    private WebTestClient webTestClient;

    @DynamicPropertySource
    static void emulator(DynamicPropertyRegistry registry) {
        registry.add("shopmcp.firebase.emulator-host", () -> System.getenv("FIRESTORE_EMULATOR_HOST"));
    }

    @Test
    void internalNotificationReachesOnlyItsRecipientsInbox() {
        String userA = Ids.newId();
        String userB = Ids.newId();

        send(userA, "Order ORD-1 confirmed");
        send(userA, "Order ORD-2 confirmed");
        send(userB, "Order ORD-3 confirmed");

        List<NotificationResponse> inboxA = awaitInbox(userA, 2);
        assertThat(inboxA).extracting(NotificationResponse::title)
                .containsExactlyInAnyOrder("Order ORD-1 confirmed", "Order ORD-2 confirmed");
        assertThat(inboxA).allSatisfy(notification -> {
            assertThat(notification.read()).isFalse();
            assertThat(notification.message()).startsWith("Payment received.");
        });
        awaitInbox(userB, 1);

        webTestClient.get().uri("/api/notifications?page=0&size=1")
                .headers(as(userA))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.content.length()").isEqualTo(1)
                .jsonPath("$.totalElements").isEqualTo(2)
                .jsonPath("$.totalPages").isEqualTo(2)
                .jsonPath("$.last").isEqualTo(false);
        unreadCount(userA, 2);
    }

    @Test
    void userCannotMarkAnotherUsersNotificationRead() {
        String userA = Ids.newId();
        String userB = Ids.newId();
        send(userB, "Order ORD-9 confirmed");
        String notificationOfB = awaitInbox(userB, 1).getFirst().id();

        webTestClient.patch().uri("/api/notifications/{id}/read", notificationOfB)
                .headers(as(userA))
                .exchange()
                .expectStatus().isNotFound()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody().jsonPath("$.code").isEqualTo("NOTIFICATION_NOT_FOUND");
        unreadCount(userB, 1);

        String firstReadAt = webTestClient.patch()
                .uri("/api/notifications/{id}/read", notificationOfB)
                .headers(as(userB))
                .exchange()
                .expectStatus().isOk()
                .expectBody(NotificationResponse.class)
                .returnResult().getResponseBody().readAt().toString();
        webTestClient.patch().uri("/api/notifications/{id}/read", notificationOfB)
                .headers(as(userB))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.read").isEqualTo(true)
                .jsonPath("$.readAt").isEqualTo(firstReadAt);
        unreadCount(userB, 0);
    }

    @Test
    void readAllMarksOnlyTheCallersNotifications() {
        String userA = Ids.newId();
        String userB = Ids.newId();
        send(userA, "Order ORD-4 confirmed");
        send(userA, "Order ORD-5 confirmed");
        send(userB, "Order ORD-6 confirmed");
        awaitInbox(userA, 2);
        awaitInbox(userB, 1);

        webTestClient.patch().uri("/api/notifications/read-all")
                .headers(as(userA))
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.updated").isEqualTo(2);
        webTestClient.patch().uri("/api/notifications/read-all")
                .headers(as(userA))
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.updated").isEqualTo(0);
        unreadCount(userA, 0);
        unreadCount(userB, 1);
        webTestClient.get().uri("/api/notifications?unreadOnly=true")
                .headers(as(userA))
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.totalElements").isEqualTo(0);
    }

    @Test
    void deviceRegistrationListAndRemovalAreScopedToTheCaller() {
        String userA = Ids.newId();
        String userB = Ids.newId();
        String token = "fcm-token:" + Ids.newId();
        String body = "{\"token\":\"" + token + "\",\"platform\":\"ANDROID\"}";

        String deviceId = webTestClient.post().uri("/api/notifications/devices")
                .headers(as(userA))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange()
                .expectStatus().isCreated()
                .expectBody(PushDeviceResponse.class)
                .returnResult().getResponseBody().id();
        webTestClient.post().uri("/api/notifications/devices")
                .headers(as(userA))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.id").isEqualTo(deviceId);
        webTestClient.get().uri("/api/notifications/devices")
                .headers(as(userA))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.length()").isEqualTo(1)
                .jsonPath("$[0].id").isEqualTo(deviceId);

        webTestClient.delete().uri("/api/notifications/devices/{id}", deviceId)
                .headers(as(userB))
                .exchange()
                .expectStatus().isNotFound()
                .expectBody().jsonPath("$.code").isEqualTo("DEVICE_NOT_FOUND");
        webTestClient.delete().uri("/api/notifications/devices/{id}", deviceId)
                .headers(as(userA))
                .exchange()
                .expectStatus().isNoContent();
        webTestClient.get().uri("/api/notifications/devices")
                .headers(as(userA))
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.length()").isEqualTo(0);
    }

    private void send(String userId, String title) {
        webTestClient.post().uri("/internal/notifications")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"recipientType\":\"USER\",\"recipientId\":\"" + userId
                        + "\",\"type\":\"ORDER_CONFIRMED\",\"title\":\"" + title
                        + "\",\"channels\":[\"IN_APP\"],\"referenceType\":\"ORDER\",\"referenceId\":\""
                        + Ids.newId() + "\"}")
                .exchange()
                .expectStatus().isAccepted()
                .expectBody().jsonPath("$.accepted").isEqualTo(1);
    }

    private List<NotificationResponse> awaitInbox(String userId, int expected) {
        return await().atMost(DELIVERY_TIMEOUT).until(() -> inbox(userId), page -> page.size() == expected);
    }

    private List<NotificationResponse> inbox(String userId) {
        return webTestClient.get().uri("/api/notifications")
                .headers(as(userId))
                .exchange()
                .expectStatus().isOk()
                .expectBody(PAGE_TYPE)
                .returnResult().getResponseBody().content();
    }

    private void unreadCount(String userId, int expected) {
        webTestClient.get().uri("/api/notifications/unread-count")
                .headers(as(userId))
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.count").isEqualTo(expected);
    }

    private static Consumer<HttpHeaders> as(String userId) {
        return GatewayTestHeaders.user(userId, "USER");
    }
}
