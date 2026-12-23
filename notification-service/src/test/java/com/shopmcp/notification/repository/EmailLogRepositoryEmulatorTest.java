package com.shopmcp.notification.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.cloud.firestore.Firestore;
import com.shopmcp.notification.config.FirebaseProperties;
import com.shopmcp.notification.entity.EmailLog;
import com.shopmcp.notification.entity.EmailStatus;
import com.shopmcp.notification.repository.support.FirestoreFactory;
import com.shopmcp.notification.repository.support.FirestoreReactive;
import com.shopmcp.notification.repository.support.FirestoreValues;
import com.shopmcp.notification.util.Ids;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import reactor.test.StepVerifier;

@EnabledIfEnvironmentVariable(named = "FIRESTORE_EMULATOR_HOST", matches = ".+")
class EmailLogRepositoryEmulatorTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private static final Instant BASE = Instant.parse("2026-10-14T10:16:03.410Z");
    private static Firestore firestore;

    @BeforeAll
    static void connect() {
        firestore = FirestoreFactory.create(new FirebaseProperties("demo-notification-email-log-test", null,
                System.getenv("FIRESTORE_EMULATOR_HOST"), null));
    }

    @AfterAll
    static void close() throws Exception {
        firestore.close();
    }

    @Test
    void savesMaskedLogAndPurgesOldOnes() {
        EmailLogRepository repository = new EmailLogRepository(firestore);
        String userId = Ids.newId();
        EmailLog old = EmailLog.create(userId, "as***@example.com", "[ShopMCP] Order confirmed", "Hi Asha,",
                EmailStatus.SENT_MOCK, null, BASE);
        EmailLog failed = EmailLog.create(userId, null, "[ShopMCP] Your store is approved", null,
                EmailStatus.FAILED, "DOWNSTREAM_TIMEOUT: user-service", BASE.plus(40, ChronoUnit.DAYS));

        StepVerifier.create(repository.save(old)).expectNext(old).expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.save(failed)).expectNext(failed).expectComplete().verify(TIMEOUT);

        StepVerifier.create(FirestoreReactive.mono(() -> firestore.collection(EmailLogRepository.COLLECTION)
                        .document(failed.id()).get()))
                .assertNext(snapshot -> {
                    assertThat(snapshot.getString("userId")).isEqualTo(userId);
                    assertThat(snapshot.getString("toEmailMasked")).isNull();
                    assertThat(snapshot.getString("status")).isEqualTo("FAILED");
                    assertThat(snapshot.getString("error")).isEqualTo("DOWNSTREAM_TIMEOUT: user-service");
                    assertThat(FirestoreValues.instant(snapshot, "createdAt")).isEqualTo(failed.createdAt());
                })
                .expectComplete().verify(TIMEOUT);

        Instant cutoff = BASE.plus(30, ChronoUnit.DAYS);
        StepVerifier.create(repository.deleteCreatedBefore(cutoff, 1000)).expectNext(1).expectComplete()
                .verify(TIMEOUT);
        StepVerifier.create(FirestoreReactive.existing(() -> firestore.collection(EmailLogRepository.COLLECTION)
                        .document(old.id()).get()))
                .expectComplete().verify(TIMEOUT);
        StepVerifier.create(FirestoreReactive.existing(() -> firestore.collection(EmailLogRepository.COLLECTION)
                        .document(failed.id()).get()))
                .expectNextCount(1)
                .expectComplete().verify(TIMEOUT);
    }
}
