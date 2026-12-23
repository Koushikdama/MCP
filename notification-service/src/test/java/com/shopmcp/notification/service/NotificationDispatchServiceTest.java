package com.shopmcp.notification.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shopmcp.notification.client.UserClient;
import com.shopmcp.notification.client.VendorClient;
import com.shopmcp.notification.client.dto.UserSummaryDto;
import com.shopmcp.notification.client.dto.VendorSummaryDto;
import com.shopmcp.notification.client.email.MockEmailSender;
import com.shopmcp.notification.client.push.PushMessage;
import com.shopmcp.notification.client.push.PushSendResult;
import com.shopmcp.notification.client.push.PushSender;
import com.shopmcp.notification.config.EmailProperties;
import com.shopmcp.notification.config.NotificationProperties;
import com.shopmcp.notification.config.PushProperties;
import com.shopmcp.notification.dto.request.SendNotificationRequest;
import com.shopmcp.notification.dto.response.NotificationAcceptedResponse;
import com.shopmcp.notification.entity.EmailLog;
import com.shopmcp.notification.entity.EmailStatus;
import com.shopmcp.notification.entity.Notification;
import com.shopmcp.notification.entity.NotificationChannel;
import com.shopmcp.notification.entity.NotificationType;
import com.shopmcp.notification.entity.PushDevice;
import com.shopmcp.notification.entity.PushPlatform;
import com.shopmcp.notification.entity.RecipientType;
import com.shopmcp.notification.exception.DownstreamTimeoutException;
import com.shopmcp.notification.exception.DownstreamUnavailableException;
import com.shopmcp.notification.exception.UserNotFoundException;
import com.shopmcp.notification.repository.EmailLogRepository;
import com.shopmcp.notification.repository.NotificationRepository;
import com.shopmcp.notification.repository.PushDeviceRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

class NotificationDispatchServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-14T10:16:03Z");
    private static final String USER_ID = "3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22";
    private static final String OTHER_USER_ID = "9b1d3c5e-2f4a-4b6c-8d7e-1a2b3c4d5e6f";
    private static final String VENDOR_ID = "5e8f2a7b-1c3d-4e9f-a0b1-c2d3e4f5a6b7";
    private static final String ORDER_ID = "0b7e5c3a-9d1f-4e2b-8a6c-4f3e2d1c0b9a";
    private static final List<NotificationChannel> BOTH = List.of(NotificationChannel.IN_APP,
            NotificationChannel.EMAIL);
    private static final List<NotificationChannel> IN_APP = List.of(NotificationChannel.IN_APP);
    private static final Duration VERIFY_TIMEOUT = Duration.ofSeconds(5);

    private UserClient userClient;
    private VendorClient vendorClient;
    private NotificationRepository notificationRepository;
    private EmailLogRepository emailLogRepository;
    private PushDeviceRepository pushDeviceRepository;
    private PushSender pushSender;
    private SimpleMeterRegistry meterRegistry;
    private NotificationDispatchService service;

    @BeforeEach
    void setUp() {
        userClient = mock(UserClient.class);
        vendorClient = mock(VendorClient.class);
        notificationRepository = mock(NotificationRepository.class);
        emailLogRepository = mock(EmailLogRepository.class);
        pushDeviceRepository = mock(PushDeviceRepository.class);
        pushSender = mock(PushSender.class);
        meterRegistry = new SimpleMeterRegistry();
        when(pushDeviceRepository.findByUserId(anyString())).thenReturn(Flux.empty());
        when(notificationRepository.saveAll(anyList()))
                .thenAnswer(invocation -> Mono.just(invocation.<List<?>>getArgument(0).size()));
        when(emailLogRepository.save(any(EmailLog.class)))
                .thenAnswer(invocation -> Mono.just(invocation.getArgument(0)));
        service = newService(Duration.ofSeconds(30));
    }

    private NotificationDispatchService newService(Duration processingTimeout) {
        EmailProperties emailProperties = new EmailProperties("mock", "ShopMCP <no-reply@shopmcp.dev>", 200);
        NotificationProperties properties = new NotificationProperties(processingTimeout, 4,
                new NotificationProperties.Retention("0 0 3 * * *", "Asia/Kolkata", 90, 30, 1000));
        PushDispatcher pushDispatcher = new PushDispatcher(pushDeviceRepository, pushSender,
                new PushProperties("mock", 10, 60, 4), meterRegistry);
        return new NotificationDispatchService(new RecipientResolver(userClient, vendorClient),
                new NotificationTemplateRegistry(emailProperties), notificationRepository, emailLogRepository,
                new MockEmailSender(), pushDispatcher, properties, emailProperties, meterRegistry,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void userRecipientGetsInAppRowAndMockEmailWithTemplateDefaults() {
        when(userClient.findById(USER_ID)).thenReturn(Mono.just(user(USER_ID, "asha@example.com", "Asha", "ACTIVE")));

        StepVerifier.create(service.process(request(RecipientType.USER, USER_ID, NotificationType.ORDER_CONFIRMED,
                        null, BOTH)))
                .expectNext(new DispatchResult(1, 1, 1, 0, 0, 0))
                .verifyComplete();

        Notification stored = singleStoredNotification();
        assertThat(stored.userId()).isEqualTo(USER_ID);
        assertThat(stored.title()).isEqualTo("Order confirmed");
        assertThat(stored.read()).isFalse();
        assertThat(stored.createdAt()).isEqualTo(NOW);
        assertThat(stored.referenceType()).isEqualTo("ORDER");
        assertThat(stored.referenceId()).isEqualTo(ORDER_ID);
        EmailLog emailLog = singleEmailLog();
        assertThat(emailLog.status()).isEqualTo(EmailStatus.SENT_MOCK);
        assertThat(emailLog.toEmailMasked()).isEqualTo("as***@example.com");
        assertThat(emailLog.subject()).isEqualTo("[ShopMCP] Order confirmed");
        assertThat(emailLog.bodyPreview()).startsWith("Hi Asha,\n\nPayment received.");
        assertThat(emailLog.error()).isNull();
        verify(vendorClient, never()).findByIds(anyList());
        assertThat(meterRegistry.counter("emails", "status", "SENT_MOCK").count()).isEqualTo(1.0);
    }

    @Test
    void storedNotificationIsPushedToTheRecipientsDevices() {
        when(pushDeviceRepository.findByUserId(USER_ID)).thenReturn(Flux.just(
                PushDevice.create(USER_ID, "token-phone", PushPlatform.ANDROID, NOW),
                PushDevice.create(USER_ID, "token-browser", PushPlatform.WEB, NOW)));
        when(pushSender.send(any(PushMessage.class))).thenReturn(Mono.just(PushSendResult.allSent(2)));

        StepVerifier.create(service.process(request(RecipientType.USER, USER_ID, NotificationType.ORDER_CONFIRMED,
                        null, IN_APP)))
                .expectNext(new DispatchResult(1, 1, 0, 0, 2, 0))
                .verifyComplete();

        ArgumentCaptor<PushMessage> captor = ArgumentCaptor.forClass(PushMessage.class);
        verify(pushSender).send(captor.capture());
        PushMessage message = captor.getValue();
        Notification stored = singleStoredNotification();
        assertThat(message.tokens()).containsExactly("token-phone", "token-browser");
        assertThat(message.title()).isEqualTo(stored.title());
        assertThat(message.body()).isEqualTo(stored.message());
        assertThat(message.data()).containsEntry("notificationId", stored.id())
                .containsEntry("type", "ORDER_CONFIRMED")
                .containsEntry("referenceType", "ORDER")
                .containsEntry("referenceId", ORDER_ID);
    }

    @Test
    void pushFailureDoesNotAffectInboxOrEmail() {
        when(userClient.findById(USER_ID)).thenReturn(Mono.just(user(USER_ID, "asha@example.com", "Asha", "ACTIVE")));
        when(pushDeviceRepository.findByUserId(USER_ID)).thenReturn(Flux.just(
                PushDevice.create(USER_ID, "token-phone", PushPlatform.ANDROID, NOW)));
        when(pushSender.send(any(PushMessage.class))).thenReturn(Mono.error(new IllegalStateException("fcm down")));

        StepVerifier.create(service.process(request(RecipientType.USER, USER_ID, NotificationType.ORDER_CONFIRMED,
                        null, BOTH)))
                .expectNext(new DispatchResult(1, 1, 1, 0, 0, 0))
                .verifyComplete();

        assertThat(meterRegistry.counter("notifications.push", "status", "error").count()).isEqualTo(1.0);
    }

    @Test
    void emailOnlyRequestSendsNoPush() {
        when(userClient.findById(USER_ID)).thenReturn(Mono.just(user(USER_ID, "asha@example.com", "Asha", "ACTIVE")));

        StepVerifier.create(service.process(request(RecipientType.USER, USER_ID, NotificationType.ORDER_CONFIRMED,
                        null, List.of(NotificationChannel.EMAIL))))
                .expectNext(new DispatchResult(1, 0, 1, 0, 0, 0))
                .verifyComplete();

        verify(pushDeviceRepository, never()).findByUserId(anyString());
        verify(pushSender, never()).send(any(PushMessage.class));
    }

    @Test
    void callerTitleAndMessageWinOverTemplate() {
        StepVerifier.create(service.process(request(RecipientType.USER, USER_ID, NotificationType.LOW_STOCK,
                        "Low stock: Boat Airdopes 141", IN_APP)))
                .expectNext(new DispatchResult(1, 1, 0, 0, 0, 0))
                .verifyComplete();

        Notification stored = singleStoredNotification();
        assertThat(stored.title()).isEqualTo("Low stock: Boat Airdopes 141");
        assertThat(stored.message()).isEqualTo("Custom message");
        verify(userClient, never()).findById(anyString());
    }

    @Test
    void vendorRecipientResolvesToOwnerUserId() {
        when(vendorClient.findByIds(List.of(VENDOR_ID)))
                .thenReturn(Flux.just(new VendorSummaryDto(VENDOR_ID, OTHER_USER_ID, "Acme Audio", "SUSPENDED")));

        StepVerifier.create(service.process(request(RecipientType.VENDOR, VENDOR_ID, NotificationType.LOW_STOCK,
                        null, IN_APP)))
                .expectNext(new DispatchResult(1, 1, 0, 0, 0, 0))
                .verifyComplete();

        assertThat(singleStoredNotification().userId()).isEqualTo(OTHER_USER_ID);
    }

    @Test
    void unknownVendorStopsWithoutWriting() {
        when(vendorClient.findByIds(List.of(VENDOR_ID))).thenReturn(Flux.empty());

        StepVerifier.create(service.process(request(RecipientType.VENDOR, VENDOR_ID, NotificationType.LOW_STOCK,
                        null, BOTH)))
                .expectNext(DispatchResult.unresolved())
                .verifyComplete();

        verify(notificationRepository, never()).saveAll(anyList());
        verify(emailLogRepository, never()).save(any());
    }

    @Test
    void vendorServiceFailureFailsTheDetachedChain() {
        when(vendorClient.findByIds(List.of(VENDOR_ID)))
                .thenReturn(Flux.error(new DownstreamUnavailableException(VendorClient.SERVICE_NAME, null)));

        StepVerifier.create(service.process(request(RecipientType.VENDOR, VENDOR_ID, NotificationType.LOW_STOCK,
                        null, IN_APP)))
                .expectError(DownstreamUnavailableException.class)
                .verify();

        verify(notificationRepository, never()).saveAll(anyList());
    }

    @Test
    void adminsFanOutUsesEmailsFromAdminList() {
        when(userClient.findAdmins()).thenReturn(Flux.just(
                user(USER_ID, "rahul@example.com", "Rahul", "ACTIVE"),
                user(OTHER_USER_ID, "meera@example.com", "Meera", "ACTIVE")));

        StepVerifier.create(service.process(request(RecipientType.ADMINS, null,
                        NotificationType.VENDOR_APPLICATION_RECEIVED, null, BOTH)))
                .expectNext(new DispatchResult(2, 2, 2, 0, 0, 0))
                .verifyComplete();

        assertThat(storedNotifications()).extracting(Notification::userId)
                .containsExactlyInAnyOrder(USER_ID, OTHER_USER_ID);
        assertThat(emailLogs(2)).extracting(EmailLog::toEmailMasked)
                .containsExactlyInAnyOrder("ra***@example.com", "me***@example.com");
        verify(userClient, never()).findById(anyString());
    }

    @Test
    void noAdminsStopsWithoutWriting() {
        when(userClient.findAdmins()).thenReturn(Flux.empty());

        StepVerifier.create(service.process(request(RecipientType.ADMINS, null,
                        NotificationType.VENDOR_APPLICATION_RECEIVED, null, IN_APP)))
                .expectNext(DispatchResult.unresolved())
                .verifyComplete();

        verify(notificationRepository, never()).saveAll(anyList());
    }

    @Test
    void oneFailedEmailLookupDoesNotStopTheOthers() {
        when(userClient.findAdmins()).thenReturn(Flux.just(
                user(USER_ID, "rahul@example.com", "Rahul", "ACTIVE"),
                user(OTHER_USER_ID, null, "Meera", "ACTIVE")));
        when(userClient.findById(OTHER_USER_ID)).thenReturn(Mono.error(new UserNotFoundException(OTHER_USER_ID)));

        StepVerifier.create(service.process(request(RecipientType.ADMINS, null,
                        NotificationType.VENDOR_APPLICATION_RECEIVED, null, BOTH)))
                .expectNext(new DispatchResult(2, 2, 1, 1, 0, 0))
                .verifyComplete();

        List<EmailLog> logs = emailLogs(2);
        EmailLog failed = logs.stream().filter(log -> log.status() == EmailStatus.FAILED).findFirst().orElseThrow();
        assertThat(failed.userId()).isEqualTo(OTHER_USER_ID);
        assertThat(failed.error()).isEqualTo("USER_NOT_FOUND");
        assertThat(failed.toEmailMasked()).isNull();
        assertThat(failed.subject()).isEqualTo("[ShopMCP] New vendor application");
    }

    @Test
    void userServiceTimeoutWritesFailedEmailLogAndKeepsInAppRow() {
        when(userClient.findById(USER_ID))
                .thenReturn(Mono.error(new DownstreamTimeoutException(UserClient.SERVICE_NAME, null)));

        StepVerifier.create(service.process(request(RecipientType.USER, USER_ID, NotificationType.VENDOR_APPROVED,
                        null, BOTH)))
                .expectNext(new DispatchResult(1, 1, 0, 1, 0, 0))
                .verifyComplete();

        assertThat(singleStoredNotification().title()).isEqualTo("Your store is approved");
        EmailLog emailLog = singleEmailLog();
        assertThat(emailLog.status()).isEqualTo(EmailStatus.FAILED);
        assertThat(emailLog.error()).isEqualTo("DOWNSTREAM_TIMEOUT: user-service");
    }

    @Test
    void disabledUserGetsNoEmailButKeepsInAppRow() {
        when(userClient.findById(USER_ID)).thenReturn(Mono.just(user(USER_ID, "asha@example.com", "Asha",
                "DISABLED")));

        StepVerifier.create(service.process(request(RecipientType.USER, USER_ID, NotificationType.ORDER_SHIPPED,
                        null, BOTH)))
                .expectNext(new DispatchResult(1, 1, 0, 0, 0, 0))
                .verifyComplete();

        verify(emailLogRepository, never()).save(any());
        verify(notificationRepository).saveAll(anyList());
    }

    @Test
    void inAppFailureDoesNotCancelEmail() {
        when(notificationRepository.saveAll(anyList())).thenReturn(Mono.error(new IllegalStateException("boom")));
        when(userClient.findById(USER_ID)).thenReturn(Mono.just(user(USER_ID, "asha@example.com", "Asha", "ACTIVE")));

        StepVerifier.create(service.process(request(RecipientType.USER, USER_ID, NotificationType.ORDER_CANCELLED,
                        null, BOTH)))
                .expectNext(new DispatchResult(1, 0, 1, 0, 0, 0))
                .verifyComplete();

        assertThat(meterRegistry.counter("notifications.dispatch.failed", "reason", "in_app").count())
                .isEqualTo(1.0);
    }

    @Test
    void emailOnlyRequestStoresNoInAppRow() {
        when(userClient.findById(USER_ID)).thenReturn(Mono.just(user(USER_ID, "asha@example.com", "Asha", "ACTIVE")));

        StepVerifier.create(service.process(request(RecipientType.USER, USER_ID, NotificationType.WELCOME, null,
                        List.of(NotificationChannel.EMAIL))))
                .expectNext(new DispatchResult(1, 0, 1, 0, 0, 0))
                .verifyComplete();

        verify(notificationRepository, never()).saveAll(anyList());
    }

    @Test
    void acceptReturnsImmediatelyAndProcessesInBackground() {
        StepVerifier.create(service.accept(request(RecipientType.USER, USER_ID, NotificationType.WELCOME, null,
                        IN_APP)))
                .expectNext(new NotificationAcceptedResponse(1))
                .verifyComplete();

        verify(notificationRepository, timeout(VERIFY_TIMEOUT.toMillis())).saveAll(anyList());
        assertThat(meterRegistry.counter("notifications.accepted", "type", "WELCOME").count()).isEqualTo(1.0);
    }

    @Test
    void acceptStillReturnsAcceptedWhenResolutionFails() {
        when(vendorClient.findByIds(List.of(VENDOR_ID)))
                .thenReturn(Flux.error(new DownstreamUnavailableException(VendorClient.SERVICE_NAME, null)));

        StepVerifier.create(service.accept(request(RecipientType.VENDOR, VENDOR_ID, NotificationType.LOW_STOCK,
                        null, IN_APP)))
                .expectNext(new NotificationAcceptedResponse(1))
                .verifyComplete();

        await().atMost(VERIFY_TIMEOUT).untilAsserted(() -> assertThat(
                meterRegistry.counter("notifications.dispatch.failed", "reason", "vendor").count()).isEqualTo(1.0));
    }

    @Test
    void hangingDownstreamIsCutByProcessingTimeout() {
        service = newService(Duration.ofMillis(200));
        when(userClient.findAdmins()).thenReturn(Flux.never());

        StepVerifier.create(service.accept(request(RecipientType.ADMINS, null,
                        NotificationType.VENDOR_APPLICATION_RECEIVED, null, IN_APP)))
                .expectNext(new NotificationAcceptedResponse(1))
                .verifyComplete();

        await().atMost(VERIFY_TIMEOUT).untilAsserted(() -> assertThat(
                meterRegistry.counter("notifications.dispatch.failed", "reason", "timeout").count()).isEqualTo(1.0));
        verify(notificationRepository, never()).saveAll(anyList());
    }

    private static SendNotificationRequest request(RecipientType recipientType, String recipientId,
                                                   NotificationType type, String title,
                                                   List<NotificationChannel> channels) {
        String message = title == null ? null : "Custom message";
        return new SendNotificationRequest(recipientType, recipientId, type, title, message, channels, "ORDER",
                ORDER_ID);
    }

    private static UserSummaryDto user(String id, String email, String firstName, String status) {
        return new UserSummaryDto(id, email, firstName, "Rao", "+919876543210", status, List.of("USER"));
    }

    @SuppressWarnings("unchecked")
    private List<Notification> storedNotifications() {
        ArgumentCaptor<List<Notification>> captor = ArgumentCaptor.forClass(List.class);
        verify(notificationRepository).saveAll(captor.capture());
        return captor.getValue();
    }

    private Notification singleStoredNotification() {
        List<Notification> stored = storedNotifications();
        assertThat(stored).hasSize(1);
        return stored.getFirst();
    }

    private List<EmailLog> emailLogs(int expected) {
        ArgumentCaptor<EmailLog> captor = ArgumentCaptor.forClass(EmailLog.class);
        verify(emailLogRepository, times(expected)).save(captor.capture());
        return captor.getAllValues();
    }

    private EmailLog singleEmailLog() {
        return emailLogs(1).getFirst();
    }
}
