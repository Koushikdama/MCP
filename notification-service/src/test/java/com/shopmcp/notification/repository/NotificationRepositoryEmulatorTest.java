package com.shopmcp.notification.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.shopmcp.notification.config.FirebaseProperties;
import com.shopmcp.notification.entity.Notification;
import com.shopmcp.notification.entity.NotificationType;
import com.shopmcp.notification.repository.support.FirestoreFactory;
import com.shopmcp.notification.repository.support.FirestoreReactive;
import com.shopmcp.notification.util.Ids;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import reactor.test.StepVerifier;

@EnabledIfEnvironmentVariable(named = "FIRESTORE_EMULATOR_HOST", matches = ".+")
class NotificationRepositoryEmulatorTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private static final Instant BASE = Instant.parse("2026-10-14T10:00:00.123456Z");
    private static final Instant RETENTION_BASE = Instant.parse("2020-01-01T00:00:00Z");
    private static Firestore firestore;

    private NotificationRepository repository;
    private String userA;
    private String userB;

    @BeforeAll
    static void connect() {
        firestore = FirestoreFactory.create(new FirebaseProperties("demo-notification-repository-test", null,
                System.getenv("FIRESTORE_EMULATOR_HOST"), null));
    }

    @AfterAll
    static void close() throws Exception {
        firestore.close();
    }

    @BeforeEach
    void setUp() {
        repository = new NotificationRepository(firestore);
        userA = Ids.newId();
        userB = Ids.newId();
    }

    @Test
    void listsNewestFirstWithFiltersAndPagination() {
        List<Notification> inbox = IntStream.range(0, 5)
                .mapToObj(index -> notification(userA, BASE.plusSeconds(index)))
                .map(notification -> notification.createdAt().equals(BASE.plusSeconds(1))
                        || notification.createdAt().equals(BASE.plusSeconds(3))
                        ? notification.markRead(BASE.plusSeconds(10))
                        : notification)
                .toList();
        save(inbox);
        save(List.of(notification(userB, BASE.plusSeconds(20)), notification(userB, BASE.plusSeconds(21))));

        StepVerifier.create(repository.findInbox(userA, false, 0, 2).map(Notification::createdAt).collectList())
                .expectNext(List.of(BASE.plusSeconds(4), BASE.plusSeconds(3)))
                .expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.findInbox(userA, false, 4, 2).map(Notification::createdAt).collectList())
                .expectNext(List.of(BASE))
                .expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.findInbox(userA, true, 0, 10).map(Notification::createdAt).collectList())
                .expectNext(List.of(BASE.plusSeconds(4), BASE.plusSeconds(2), BASE))
                .expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.countInbox(userA, false)).expectNext(5L).expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.countInbox(userA, true)).expectNext(3L).expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.countInbox(userB, true)).expectNext(2L).expectComplete().verify(TIMEOUT);
    }

    @Test
    void roundTripsEveryField() {
        Notification original = notification(userA, BASE);
        save(List.of(original));

        StepVerifier.create(repository.findInbox(userA, false, 0, 1))
                .assertNext(found -> assertThat(found).isEqualTo(original))
                .expectComplete().verify(TIMEOUT);
    }

    @Test
    void markReadKeepsFirstReadAtAndIsOwnerScoped() {
        Notification notification = notification(userA, BASE);
        save(List.of(notification));
        Instant firstRead = BASE.plus(5, ChronoUnit.MINUTES);

        StepVerifier.create(repository.markRead(notification.id(), userB, firstRead))
                .expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.markRead(notification.id(), userA, firstRead))
                .assertNext(read -> {
                    assertThat(read.read()).isTrue();
                    assertThat(read.readAt()).isEqualTo(firstRead);
                })
                .expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.markRead(notification.id(), userA, firstRead.plusSeconds(60)))
                .assertNext(read -> assertThat(read.readAt()).isEqualTo(firstRead))
                .expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.markRead(Ids.newId(), userA, firstRead))
                .expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.countInbox(userA, true)).expectNext(0L).expectComplete().verify(TIMEOUT);
    }

    @Test
    void markAllReadUpdatesAcrossBatchesAndLeavesOthersAlone() {
        int count = FirestoreBatches.MAX_WRITES_PER_BATCH + 20;
        Instant readAt = BASE.plus(1, ChronoUnit.HOURS);
        save(IntStream.range(0, count).mapToObj(index -> notification(userA, BASE.plusMillis(index))).toList());
        Notification arrivedLater = notification(userA, readAt.plusSeconds(1));
        save(List.of(arrivedLater, notification(userB, BASE)));

        StepVerifier.create(repository.markAllRead(userA, readAt)).expectNext(count).expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.countInbox(userA, true)).expectNext(1L).expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.findInbox(userA, true, 0, 10).map(Notification::id))
                .expectNext(arrivedLater.id())
                .expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.countInbox(userB, true)).expectNext(1L).expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.markAllRead(userA, readAt)).expectNext(0).expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.findInbox(userA, false, count, 1))
                .assertNext(read -> assertThat(read.readAt()).isEqualTo(readAt))
                .expectComplete().verify(TIMEOUT);
    }

    @Test
    void retentionDeletesOnlyOldReadNotificationsUpToLimit() {
        Instant cutoff = RETENTION_BASE.plus(90, ChronoUnit.DAYS);
        String user = Ids.newId();
        Notification oldReadOne = notification(user, RETENTION_BASE).markRead(RETENTION_BASE.plusSeconds(1));
        Notification oldReadTwo = notification(user, RETENTION_BASE.plusSeconds(1))
                .markRead(RETENTION_BASE.plusSeconds(2));
        Notification oldUnread = notification(user, RETENTION_BASE.plusSeconds(2));
        Notification recentRead = notification(user, cutoff.plusSeconds(1)).markRead(cutoff.plusSeconds(2));
        save(List.of(oldReadOne, oldReadTwo, oldUnread, recentRead));

        StepVerifier.create(repository.deleteReadCreatedBefore(cutoff, 1)).expectNext(1).expectComplete()
                .verify(TIMEOUT);
        StepVerifier.create(repository.deleteReadCreatedBefore(cutoff, 10)).expectNext(1).expectComplete()
                .verify(TIMEOUT);
        StepVerifier.create(repository.deleteReadCreatedBefore(cutoff, 10)).expectNext(0).expectComplete()
                .verify(TIMEOUT);
        StepVerifier.create(repository.findInbox(user, false, 0, 10).map(Notification::id).collectList())
                .assertNext(ids -> assertThat(ids).containsExactly(recentRead.id(), oldUnread.id()))
                .expectComplete().verify(TIMEOUT);
    }

    @Test
    void storedDocumentUsesCamelCaseFieldsAndTimestamps() {
        Notification notification = notification(userA, BASE);
        save(List.of(notification));

        StepVerifier.create(FirestoreReactive.mono(() -> firestore.collection(NotificationRepository.COLLECTION)
                        .document(notification.id()).get()))
                .assertNext(snapshot -> assertDocument(snapshot, notification))
                .expectComplete().verify(TIMEOUT);
    }

    private static void assertDocument(DocumentSnapshot snapshot, Notification notification) {
        assertThat(snapshot.getString("id")).isEqualTo(notification.id());
        assertThat(snapshot.getString("userId")).isEqualTo(notification.userId());
        assertThat(snapshot.getString("type")).isEqualTo("ORDER_CONFIRMED");
        assertThat(snapshot.getBoolean("read")).isFalse();
        assertThat(snapshot.getTimestamp("createdAt")).isNotNull();
        assertThat(snapshot.getTimestamp("updatedAt")).isNotNull();
    }

    private void save(List<Notification> notifications) {
        StepVerifier.create(repository.saveAll(notifications))
                .expectNext(notifications.size())
                .expectComplete().verify(TIMEOUT);
    }

    private static Notification notification(String userId, Instant createdAt) {
        return Notification.create(userId, NotificationType.ORDER_CONFIRMED, "Order confirmed", "Payment received.",
                "ORDER", Ids.newId(), createdAt);
    }
}
