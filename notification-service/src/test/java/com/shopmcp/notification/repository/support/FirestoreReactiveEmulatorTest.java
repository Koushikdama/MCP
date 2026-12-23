package com.shopmcp.notification.repository.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.Firestore;
import com.shopmcp.notification.config.FirebaseProperties;
import com.shopmcp.notification.util.Ids;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@EnabledIfEnvironmentVariable(named = "FIRESTORE_EMULATOR_HOST", matches = ".+")
class FirestoreReactiveEmulatorTest {

    private static final String STOCK = "stock";
    private static final Duration TIMEOUT = Duration.ofSeconds(20);
    private static Firestore firestore;

    @BeforeAll
    static void connect() {
        firestore = FirestoreFactory.create(new FirebaseProperties("demo-notification-service", null,
                System.getenv("FIRESTORE_EMULATOR_HOST"), null));
    }

    @AfterAll
    static void close() throws Exception {
        firestore.close();
    }

    @Test
    void writesReadsAndCounts() {
        String collection = "items-" + Ids.newId();
        Mono<Long> flow = FirestoreReactive.mono(() -> firestore.collection(collection).document("a")
                        .set(Map.of("name", "first")))
                .then(FirestoreReactive.mono(() -> firestore.collection(collection).document("b")
                        .set(Map.of("name", "second"))))
                .then(FirestoreReactive.count(firestore.collection(collection)));

        StepVerifier.create(flow).expectNext(2L).expectComplete().verify(TIMEOUT);
        StepVerifier.create(FirestoreReactive.existing(() -> firestore.collection(collection).document("zzz").get()))
                .expectComplete().verify(TIMEOUT);
    }

    @Test
    void concurrentTransactionsNeverOversell() {
        DocumentReference item = firestore.collection("inventory-" + Ids.newId()).document("product-1");
        StepVerifier.create(FirestoreReactive.mono(() -> item.set(Map.of(STOCK, 1L))))
                .expectNextCount(1).expectComplete().verify(TIMEOUT);

        Flux<Boolean> attempts = Flux.range(0, 5)
                .flatMap(attempt -> reserveOne(item));

        StepVerifier.create(attempts.collectList())
                .assertNext(results -> assertThat(results.stream().filter(Boolean::booleanValue).count())
                        .isEqualTo(1))
                .expectComplete().verify(TIMEOUT);
        StepVerifier.create(FirestoreReactive.mono(item::get).map(snapshot -> snapshot.getLong(STOCK)))
                .expectNext(0L).expectComplete().verify(TIMEOUT);
    }

    private Mono<Boolean> reserveOne(DocumentReference item) {
        return FirestoreReactive.transaction(firestore, transaction ->
                FirestoreReactive.mono(() -> transaction.get(item)).map(snapshot -> {
                    long stock = snapshot.getLong(STOCK);
                    if (stock < 1) {
                        return false;
                    }
                    transaction.update(item, Map.of(STOCK, stock - 1));
                    return true;
                }));
    }

    @Test
    void emptyTransactionBodyCompletesEmpty() {
        StepVerifier.create(FirestoreReactive.transaction(firestore, transaction -> Mono.<List<String>>empty()))
                .expectComplete().verify(TIMEOUT);
    }
}
