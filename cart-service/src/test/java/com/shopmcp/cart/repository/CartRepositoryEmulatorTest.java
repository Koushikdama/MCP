package com.shopmcp.cart.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.cloud.firestore.Firestore;
import com.shopmcp.cart.config.FirebaseProperties;
import com.shopmcp.cart.entity.Cart;
import com.shopmcp.cart.entity.CartItem;
import com.shopmcp.cart.exception.CartItemNotFoundException;
import com.shopmcp.cart.repository.support.FirestoreFactory;
import com.shopmcp.cart.util.Ids;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@EnabledIfEnvironmentVariable(named = "FIRESTORE_EMULATOR_HOST", matches = ".+")
class CartRepositoryEmulatorTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private static final int CONCURRENT_ADDS = 8;
    private static Firestore firestore;
    private static CartRepository repository;

    @BeforeAll
    static void connect() {
        firestore = FirestoreFactory.create(new FirebaseProperties("demo-cart-service-repository", null,
                System.getenv("FIRESTORE_EMULATOR_HOST"), null));
        repository = new CartRepository(firestore);
    }

    @AfterAll
    static void close() throws Exception {
        firestore.close();
    }

    @Test
    void missingCartIsEmpty() {
        StepVerifier.create(repository.findByUserId(Ids.newId())).expectComplete().verify(TIMEOUT);
    }

    @Test
    void savedCartRoundTripsWithLinesOrderedByAddedAt() {
        String userId = Ids.newId();
        String first = Ids.newId();
        String second = Ids.newId();
        Instant earlier = Instant.parse("2026-10-14T08:55:12.123456Z");
        Instant later = earlier.plus(5, ChronoUnit.MINUTES);

        Mono<Cart> flow = repository.update(userId, current -> Cart.create(userId, earlier)
                        .withLine(CartItem.newLine(second, 1, later), later)
                        .withLine(CartItem.newLine(first, 2, earlier), later))
                .then(repository.findByUserId(userId));

        StepVerifier.create(flow)
                .assertNext(cart -> {
                    assertThat(cart.userId()).isEqualTo(userId);
                    assertThat(cart.createdAt()).isEqualTo(earlier);
                    assertThat(cart.updatedAt()).isEqualTo(later);
                    assertThat(cart.items()).extracting(CartItem::productId).containsExactly(first, second);
                    assertThat(cart.items()).extracting(CartItem::quantity).containsExactly(2, 1);
                    assertThat(cart.items().getFirst().addedAt()).isEqualTo(earlier);
                })
                .expectComplete().verify(TIMEOUT);
    }

    @Test
    void concurrentAddsOfTheSameProductSumTheirQuantities() {
        String userId = Ids.newId();
        String productId = Ids.newId();

        Flux<Cart> adds = Flux.range(0, CONCURRENT_ADDS)
                .flatMap(attempt -> repository.update(userId, current -> addOne(userId, current, productId)));

        StepVerifier.create(adds.then(repository.findByUserId(userId)))
                .assertNext(cart -> {
                    assertThat(cart.items()).hasSize(1);
                    assertThat(cart.quantityOf(productId)).isEqualTo(CONCURRENT_ADDS);
                })
                .expectComplete().verify(TIMEOUT);
    }

    @Test
    void failedChangeWritesNothingAndKeepsItsException() {
        String userId = Ids.newId();
        String productId = Ids.newId();

        Mono<Cart> failing = repository.update(userId, current -> {
            throw new CartItemNotFoundException(productId);
        });

        StepVerifier.create(failing).expectError(CartItemNotFoundException.class).verify(TIMEOUT);
        StepVerifier.create(repository.findByUserId(userId)).expectComplete().verify(TIMEOUT);
    }

    @Test
    void deleteIsIdempotent() {
        String userId = Ids.newId();
        Mono<Cart> flow = repository.update(userId, current -> addOne(userId, current, Ids.newId()))
                .then(repository.deleteByUserId(userId))
                .then(repository.deleteByUserId(userId))
                .then(repository.findByUserId(userId));

        StepVerifier.create(flow).expectComplete().verify(TIMEOUT);
    }

    @Test
    void oneUsersCartNeverContainsAnotherUsersLines() {
        String userA = Ids.newId();
        String userB = Ids.newId();
        String productOfA = Ids.newId();
        String productOfB = Ids.newId();

        Mono<Cart> flow = repository.update(userA, current -> addOne(userA, current, productOfA))
                .then(repository.update(userB, current -> addOne(userB, current, productOfB)))
                .then(repository.findByUserId(userA));

        StepVerifier.create(flow)
                .assertNext(cart -> {
                    assertThat(cart.userId()).isEqualTo(userA);
                    assertThat(cart.productIds()).containsExactly(productOfA);
                })
                .expectComplete().verify(TIMEOUT);
    }

    private static Cart addOne(String userId, Optional<Cart> current, String productId) {
        Instant now = Instant.now();
        Cart cart = current.orElseGet(() -> Cart.create(userId, now));
        CartItem line = cart.line(productId)
                .map(existing -> existing.withQuantity(existing.quantity() + 1, now))
                .orElseGet(() -> CartItem.newLine(productId, 1, now));
        return cart.withLine(line, now);
    }
}
