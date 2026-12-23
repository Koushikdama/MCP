package com.shopmcp.notification.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shopmcp.notification.client.InternalClientConfig;
import com.shopmcp.notification.config.WebSupportConfig;
import com.shopmcp.notification.dto.request.SendNotificationRequest;
import com.shopmcp.notification.dto.response.NotificationAcceptedResponse;
import com.shopmcp.notification.entity.NotificationChannel;
import com.shopmcp.notification.entity.NotificationType;
import com.shopmcp.notification.entity.RecipientType;
import com.shopmcp.notification.security.SecurityConfig;
import com.shopmcp.notification.security.SecuritySupportConfig;
import com.shopmcp.notification.service.NotificationDispatchService;
import com.shopmcp.notification.service.NotificationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webflux.test.autoconfigure.WebFluxTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;

@WebFluxTest(controllers = {NotificationController.class, InternalNotificationController.class})
@Import({WebSupportConfig.class, SecuritySupportConfig.class, InternalClientConfig.class, SecurityConfig.class})
class InternalNotificationControllerTest {

    private static final String PATH = "/internal/notifications";
    private static final String VENDOR_ID = "5e8f2a7b-1c3d-4e9f-a0b1-c2d3e4f5a6b7";
    private static final String VALID_BODY = """
            {"recipientType":"VENDOR","recipientId":"5e8f2a7b-1c3d-4e9f-a0b1-c2d3e4f5a6b7","type":"LOW_STOCK",
             "title":"Low stock: Boat Airdopes 141","message":"Only 3 left. Restock soon.",
             "channels":["IN_APP","EMAIL","EMAIL"],"referenceType":"PRODUCT",
             "referenceId":"e2d4f6a8-1b3c-4d5e-9f70-8a9b0c1d2e3f"}
            """;

    @Autowired
    private WebTestClient webTestClient;

    @MockitoBean
    private NotificationDispatchService dispatchService;

    @MockitoBean
    private NotificationService notificationService;

    @BeforeEach
    void setUp() {
        when(dispatchService.accept(any())).thenReturn(Mono.just(new NotificationAcceptedResponse(1)));
    }

    @Test
    void requestWithoutAnyHeadersIsAccepted() {
        post(VALID_BODY)
                .expectStatus().isAccepted()
                .expectBody().json("{\"accepted\":1}");
    }

    @Test
    void validRequestIsAcceptedWithNormalisedChannels() {
        post(VALID_BODY)
                .expectStatus().isAccepted()
                .expectBody().json("{\"accepted\":1}");

        ArgumentCaptor<SendNotificationRequest> captor = ArgumentCaptor.forClass(SendNotificationRequest.class);
        verify(dispatchService).accept(captor.capture());
        SendNotificationRequest request = captor.getValue();
        assertThat(request.recipientType()).isEqualTo(RecipientType.VENDOR);
        assertThat(request.recipientId()).isEqualTo(VENDOR_ID);
        assertThat(request.type()).isEqualTo(NotificationType.LOW_STOCK);
        assertThat(request.channels()).containsExactly(NotificationChannel.IN_APP, NotificationChannel.EMAIL);
    }

    @Test
    void adminsRequestWithoutOptionalFieldsDefaultsToInApp() {
        post("{\"recipientType\":\"ADMINS\",\"type\":\"VENDOR_APPLICATION_RECEIVED\",\"title\":\"  \"}")
                .expectStatus().isAccepted();

        ArgumentCaptor<SendNotificationRequest> captor = ArgumentCaptor.forClass(SendNotificationRequest.class);
        verify(dispatchService).accept(captor.capture());
        assertThat(captor.getValue().channels()).containsExactly(NotificationChannel.IN_APP);
        assertThat(captor.getValue().title()).isNull();
    }

    @Test
    void adminsWithRecipientIdIsInvalid() {
        assertValidationFailed("{\"recipientType\":\"ADMINS\",\"recipientId\":\"" + VENDOR_ID
                + "\",\"type\":\"LOW_STOCK\"}");
    }

    @Test
    void userWithoutRecipientIdIsInvalid() {
        assertValidationFailed("{\"recipientType\":\"USER\",\"type\":\"WELCOME\"}");
    }

    @Test
    void missingTypeIsInvalid() {
        assertValidationFailed("{\"recipientType\":\"USER\",\"recipientId\":\"" + VENDOR_ID + "\"}");
    }

    @Test
    void unknownTypeIsInvalid() {
        assertValidationFailed("{\"recipientType\":\"USER\",\"recipientId\":\"" + VENDOR_ID
                + "\",\"type\":\"SOMETHING_ELSE\"}");
    }

    @Test
    void unknownChannelIsInvalid() {
        assertValidationFailed("{\"recipientType\":\"USER\",\"recipientId\":\"" + VENDOR_ID
                + "\",\"type\":\"WELCOME\",\"channels\":[\"SMS\"]}");
    }

    @Test
    void nonUuidRecipientIsInvalid() {
        assertValidationFailed("{\"recipientType\":\"USER\",\"recipientId\":\"abc\",\"type\":\"WELCOME\"}");
    }

    @Test
    void tooLongTitleIsInvalid() {
        assertValidationFailed("{\"recipientType\":\"USER\",\"recipientId\":\"" + VENDOR_ID
                + "\",\"type\":\"WELCOME\",\"title\":\"" + "x".repeat(151) + "\"}");
    }

    @Test
    void lowercaseReferenceTypeIsInvalid() {
        assertValidationFailed("{\"recipientType\":\"USER\",\"recipientId\":\"" + VENDOR_ID
                + "\",\"type\":\"WELCOME\",\"referenceType\":\"order\"}");
    }

    @Test
    void unreadableJsonIsMalformed() {
        post("{not json")
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("MALFORMED_REQUEST");
    }

    private void assertValidationFailed(String body) {
        post(body)
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("VALIDATION_FAILED");
        verify(dispatchService, never()).accept(any());
    }

    private WebTestClient.ResponseSpec post(String body) {
        return webTestClient.post().uri(PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange();
    }
}
