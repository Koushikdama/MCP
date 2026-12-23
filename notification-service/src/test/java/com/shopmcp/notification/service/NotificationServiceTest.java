package com.shopmcp.notification.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.shopmcp.notification.entity.Notification;
import com.shopmcp.notification.entity.NotificationType;
import com.shopmcp.notification.exception.NotificationNotFoundException;
import com.shopmcp.notification.repository.NotificationRepository;
import com.shopmcp.notification.web.PageQuery;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

class NotificationServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-14T10:42:11.087Z");
    private static final Instant CREATED = Instant.parse("2026-10-14T10:16:03.120Z");
    private static final String USER_ID = "3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22";
    private static final String NOTIFICATION_ID = "6f1e2d3c-4b5a-4968-8776-5a4b3c2d1e0f";

    private NotificationRepository repository;
    private NotificationService service;

    @BeforeEach
    void setUp() {
        repository = mock(NotificationRepository.class);
        service = new NotificationService(repository, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void listCombinesPageAndTotal() {
        PageQuery pageQuery = PageQuery.of(1, 2);
        when(repository.findInbox(USER_ID, true, 2, 2)).thenReturn(Flux.just(notification(false)));
        when(repository.countInbox(USER_ID, true)).thenReturn(Mono.just(3L));

        StepVerifier.create(service.list(USER_ID, true, pageQuery))
                .assertNext(page -> {
                    assertThat(page.content()).hasSize(1);
                    assertThat(page.content().getFirst().id()).isEqualTo(NOTIFICATION_ID);
                    assertThat(page.content().getFirst().readAt()).isNull();
                    assertThat(page.page()).isEqualTo(1);
                    assertThat(page.size()).isEqualTo(2);
                    assertThat(page.totalElements()).isEqualTo(3);
                    assertThat(page.totalPages()).isEqualTo(2);
                    assertThat(page.last()).isTrue();
                })
                .verifyComplete();
    }

    @Test
    void unreadCountComesFromRepository() {
        when(repository.countInbox(USER_ID, true)).thenReturn(Mono.just(4L));

        StepVerifier.create(service.countUnread(USER_ID))
                .assertNext(response -> assertThat(response.count()).isEqualTo(4))
                .verifyComplete();
    }

    @Test
    void markReadReturnsUpdatedNotification() {
        when(repository.markRead(NOTIFICATION_ID, USER_ID, NOW))
                .thenReturn(Mono.just(notification(false).markRead(NOW)));

        StepVerifier.create(service.markRead(USER_ID, NOTIFICATION_ID))
                .assertNext(response -> {
                    assertThat(response.read()).isTrue();
                    assertThat(response.readAt()).isEqualTo(NOW);
                })
                .verifyComplete();
    }

    @Test
    void markReadOfUnknownOrForeignNotificationIsNotFound() {
        when(repository.markRead(NOTIFICATION_ID, USER_ID, NOW)).thenReturn(Mono.empty());

        StepVerifier.create(service.markRead(USER_ID, NOTIFICATION_ID))
                .expectErrorSatisfies(error -> assertThat(error)
                        .isInstanceOf(NotificationNotFoundException.class)
                        .extracting("code").isEqualTo("NOTIFICATION_NOT_FOUND"))
                .verify();
    }

    @Test
    void markAllReadReportsUpdatedCount() {
        when(repository.markAllRead(USER_ID, NOW)).thenReturn(Mono.just(3));

        StepVerifier.create(service.markAllRead(USER_ID))
                .assertNext(response -> assertThat(response.updated()).isEqualTo(3))
                .verifyComplete();
    }

    private static Notification notification(boolean read) {
        return new Notification(NOTIFICATION_ID, USER_ID, NotificationType.ORDER_CONFIRMED, "Order confirmed",
                "Payment received.", "ORDER", "0b7e5c3a-9d1f-4e2b-8a6c-4f3e2d1c0b9a", read, null, CREATED);
    }
}
