package com.shopmcp.notification.repository;

import com.google.cloud.firestore.Firestore;
import com.shopmcp.notification.config.FirebaseProperties;
import com.shopmcp.notification.entity.PushDevice;
import com.shopmcp.notification.entity.PushPlatform;
import com.shopmcp.notification.repository.support.FirestoreFactory;
import com.shopmcp.notification.util.Ids;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import reactor.test.StepVerifier;

@EnabledIfEnvironmentVariable(named = "FIRESTORE_EMULATOR_HOST", matches = ".+")
class PushDeviceRepositoryEmulatorTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private static final Instant BASE = Instant.parse("2026-10-14T10:00:00.123456Z");
    private static Firestore firestore;

    private PushDeviceRepository repository;
    private String userA;
    private String userB;

    @BeforeAll
    static void connect() {
        firestore = FirestoreFactory.create(new FirebaseProperties("demo-push-device-repository-test", null,
                System.getenv("FIRESTORE_EMULATOR_HOST"), null));
    }

    @AfterAll
    static void close() throws Exception {
        firestore.close();
    }

    @BeforeEach
    void setUp() {
        repository = new PushDeviceRepository(firestore);
        userA = Ids.newId();
        userB = Ids.newId();
    }

    @Test
    void savesFindsAndListsNewestFirst() {
        PushDevice older = device(userA, BASE);
        PushDevice newer = device(userA, BASE.plusSeconds(5));
        save(older);
        save(newer);
        save(device(userB, BASE));

        StepVerifier.create(repository.findById(older.id()))
                .expectNext(older)
                .expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.findByUserId(userA).map(PushDevice::id).collectList())
                .expectNext(List.of(newer.id(), older.id()))
                .expectComplete().verify(TIMEOUT);
    }

    @Test
    void savingAgainOverwritesTheDevice() {
        PushDevice device = device(userA, BASE);
        save(device);
        PushDevice moved = PushDevice.create(userB, device.token(), PushPlatform.WEB, BASE.plusSeconds(60));
        save(moved);

        StepVerifier.create(repository.findById(device.id()))
                .expectNext(moved)
                .expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.findByUserId(userA).count())
                .expectNext(0L)
                .expectComplete().verify(TIMEOUT);
    }

    @Test
    void onlyTheOwnerCanDelete() {
        PushDevice device = device(userA, BASE);
        save(device);

        StepVerifier.create(repository.deleteOwned(device.id(), userB))
                .expectNext(false)
                .expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.deleteOwned(device.id(), userA))
                .expectNext(true)
                .expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.findById(device.id()))
                .expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.deleteOwned(device.id(), userA))
                .expectNext(false)
                .expectComplete().verify(TIMEOUT);
    }

    @Test
    void deletesByIdsAndStaleDevices() {
        Instant stale = Instant.parse("2001-01-01T00:00:00Z");
        PushDevice first = device(userA, stale);
        PushDevice second = device(userA, stale.plusSeconds(1));
        PushDevice fresh = device(userA, BASE);
        PushDevice removed = device(userB, BASE);
        StepVerifier.create(repository.deleteSeenBefore(stale.plusSeconds(10), 1000))
                .expectNextCount(1)
                .expectComplete().verify(TIMEOUT);
        List.of(first, second, fresh, removed).forEach(this::save);

        StepVerifier.create(repository.deleteByIds(List.of(removed.id())))
                .expectNext(1)
                .expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.deleteSeenBefore(stale.plusSeconds(10), 1000))
                .expectNext(2)
                .expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.findByUserId(userA).map(PushDevice::id).collectList())
                .expectNext(List.of(fresh.id()))
                .expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.findByUserId(userB).count())
                .expectNext(0L)
                .expectComplete().verify(TIMEOUT);
    }

    private void save(PushDevice device) {
        StepVerifier.create(repository.save(device)).expectNext(device).expectComplete().verify(TIMEOUT);
    }

    private static PushDevice device(String userId, Instant seenAt) {
        return PushDevice.create(userId, "token-" + Ids.newId(), PushPlatform.ANDROID, seenAt);
    }
}
