package com.shopmcp.order.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.cloud.firestore.Firestore;
import com.shopmcp.order.entity.IdempotencyScope;
import com.shopmcp.order.entity.IdempotencyStatus;
import com.shopmcp.order.exception.IdempotencyKeyReusedException;
import com.shopmcp.order.exception.IdempotencyRequestInProgressException;
import com.shopmcp.order.exception.OrderNotFoundException;
import com.shopmcp.order.exception.PaymentDeclinedException;
import com.shopmcp.order.service.IdempotencyService;
import com.shopmcp.order.service.IdempotentRequest;
import com.shopmcp.order.service.IdempotentResult;
import com.shopmcp.order.service.OrderMetrics;
import com.shopmcp.order.support.EmulatorFirestore;
import com.shopmcp.order.support.JsonMappers;
import com.shopmcp.order.support.MutableClock;
import com.shopmcp.order.support.TestData;
import com.shopmcp.order.util.Ids;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.test.StepVerifier;
import tools.jackson.databind.JsonNode;

@EnabledIfEnvironmentVariable(named = EmulatorFirestore.HOST_VARIABLE, matches = ".+")
class IdempotencyEmulatorTest {

    private static final String PATH = "/api/orders/checkout";
    private static final Map<String, Object> BODY = Map.of("addressId", TestData.ADDRESS_ID);
    private static final Map<String, Object> OTHER_BODY = Map.of("addressId", TestData.PRODUCT_A);

    private static Firestore firestore;
    private static IdempotencyRepository repository;

    private MutableClock clock;
    private IdempotencyService service;
    private AtomicInteger executions;

    @BeforeAll
    static void connect() {
        firestore = EmulatorFirestore.create();
        repository = new IdempotencyRepository(firestore);
    }

    @AfterAll
    static void close() throws Exception {
        firestore.close();
    }

    @BeforeEach
    void setUp() {
        clock = new MutableClock(TestData.NOW);
        service = new IdempotencyService(repository, JsonMappers.responseMapper(), TestData.orderProperties(),
                new OrderMetrics(new SimpleMeterRegistry()), clock);
        executions = new AtomicInteger();
    }

    @Test
    void completedRequestIsReplayed() {
        IdempotentRequest request = request(Ids.newId(), BODY);

        StepVerifier.create(service.execute(request, this::created))
                .assertNext(result -> assertThat(result.replayed()).isFalse())
                .verifyComplete();
        StepVerifier.create(service.execute(request, this::created))
                .assertNext(result -> {
                    assertThat(result.replayed()).isTrue();
                    assertThat(result.status()).isEqualTo(201);
                    assertThat(result.resourceId()).isEqualTo("order-1");
                    assertThat(((JsonNode) result.body()).get("orderNumber").asString()).isEqualTo("ORD-1");
                })
                .verifyComplete();
        assertThat(executions).hasValue(1);
        StepVerifier.create(repository.findById(service.recordId(request)))
                .assertNext(record -> {
                    assertThat(record.status()).isEqualTo(IdempotencyStatus.COMPLETED);
                    assertThat(record.expiresAt()).isEqualTo(TestData.NOW.plus(Duration.ofHours(24)));
                })
                .verifyComplete();
    }

    @Test
    void sameKeyWithAnotherBodyIsRejected() {
        String userId = Ids.newId();
        service.execute(request(userId, BODY), this::created).as(StepVerifier::create).expectNextCount(1)
                .verifyComplete();

        StepVerifier.create(service.execute(request(userId, OTHER_BODY), this::created))
                .expectError(IdempotencyKeyReusedException.class)
                .verify();
        assertThat(executions).hasValue(1);
    }

    @Test
    void sameKeyFromAnotherUserIsIndependent() {
        service.execute(request(Ids.newId(), BODY), this::created).as(StepVerifier::create).expectNextCount(1)
                .verifyComplete();

        StepVerifier.create(service.execute(request(Ids.newId(), OTHER_BODY), this::created))
                .assertNext(result -> assertThat(result.replayed()).isFalse())
                .verifyComplete();
    }

    @Test
    void concurrentDuplicateIsInProgressUntilTheFirstFinishes() {
        IdempotentRequest request = request(Ids.newId(), BODY);
        Sinks.One<IdempotentResult> gate = Sinks.one();
        Runnable duplicateThenRelease = () -> {
            StepVerifier.create(service.execute(request, this::created))
                    .expectError(IdempotencyRequestInProgressException.class)
                    .verify();
            gate.tryEmitValue(IdempotentResult.created(Map.of("orderNumber", "ORD-1"), "order-1"));
        };

        StepVerifier.create(service.execute(request, gate::asMono))
                .expectSubscription()
                .expectNoEvent(Duration.ofMillis(300))
                .then(duplicateThenRelease)
                .expectNextCount(1)
                .verifyComplete();
        assertThat(executions).hasValue(0);
    }

    @Test
    void staleClaimIsTakenOver() {
        IdempotentRequest request = request(Ids.newId(), BODY);
        Sinks.One<IdempotentResult> never = Sinks.one();
        service.execute(request, never::asMono).subscribe();
        StepVerifier.create(Mono.defer(() -> repository.findById(service.recordId(request)))
                        .repeatWhenEmpty(40, attempts -> attempts.delayElements(Duration.ofMillis(50))))
                .assertNext(record -> assertThat(record.status()).isEqualTo(IdempotencyStatus.IN_PROGRESS))
                .verifyComplete();

        clock.advance(Duration.ofMinutes(3));

        StepVerifier.create(service.execute(request, this::created))
                .assertNext(result -> assertThat(result.replayed()).isFalse())
                .verifyComplete();
        assertThat(executions).hasValue(1);
    }

    @Test
    void retryableFailureReleasesTheKey() {
        IdempotentRequest request = request(Ids.newId(), BODY);

        StepVerifier.create(service.execute(request, () -> Mono.error(new OrderNotFoundException("x"))))
                .expectError(OrderNotFoundException.class)
                .verify();
        StepVerifier.create(repository.findById(service.recordId(request))).verifyComplete();
        StepVerifier.create(service.execute(request, this::created))
                .assertNext(result -> assertThat(result.replayed()).isFalse())
                .verifyComplete();
    }

    @Test
    void finalFailureIsStoredAndReplayed() {
        IdempotentRequest request = new IdempotentRequest(Ids.newId(), IdempotencyScope.PAY, Ids.newId(),
                "/api/orders/o-1/pay", Map.of("method", "CARD", "cardToken", "tok_fail"));
        PaymentDeclinedException declined = new PaymentDeclinedException("p-1", "CARD_DECLINED",
                "Card declined by issuer.", "Card declined by issuer. Try another card or UPI before 10:30 UTC.");

        StepVerifier.create(service.execute(request, () -> Mono.error(declined)))
                .expectError(PaymentDeclinedException.class)
                .verify();
        StepVerifier.create(service.execute(request, this::created))
                .assertNext(result -> {
                    assertThat(result.replayed()).isTrue();
                    assertThat(result.status()).isEqualTo(402);
                    assertThat(result.isProblem()).isTrue();
                    JsonNode body = (JsonNode) result.body();
                    assertThat(body.get("code").asString()).isEqualTo("PAYMENT_DECLINED");
                    assertThat(body.get("paymentId").asString()).isEqualTo("p-1");
                    assertThat(body.get("instance").asString()).isEqualTo("/api/orders/o-1/pay");
                })
                .verifyComplete();
        assertThat(executions).hasValue(0);
    }

    @Test
    void expiredRecordIsReplacedAndCleanedUp() {
        IdempotentRequest request = request(Ids.newId(), BODY);
        service.execute(request, this::created).as(StepVerifier::create).expectNextCount(1).verifyComplete();

        clock.advance(Duration.ofHours(25));

        StepVerifier.create(service.execute(request(request.userId(), OTHER_BODY, request.key()), this::created))
                .assertNext(result -> assertThat(result.replayed()).isFalse())
                .verifyComplete();

        IdempotentRequest old = request(Ids.newId(), BODY);
        service.execute(old, this::created).as(StepVerifier::create).expectNextCount(1).verifyComplete();
        clock.advance(Duration.ofHours(25));

        StepVerifier.create(service.deleteExpired(1000))
                .assertNext(deleted -> assertThat(deleted).isGreaterThanOrEqualTo(2))
                .verifyComplete();
        StepVerifier.create(repository.findById(service.recordId(old))).verifyComplete();
    }

    private Mono<IdempotentResult> created() {
        return Mono.fromSupplier(() -> {
            executions.incrementAndGet();
            return IdempotentResult.created(Map.of("orderNumber", "ORD-1"), "order-1");
        });
    }

    private static IdempotentRequest request(String userId, Object body) {
        return request(userId, body, TestData.IDEMPOTENCY_KEY);
    }

    private static IdempotentRequest request(String userId, Object body, String key) {
        return new IdempotentRequest(userId, IdempotencyScope.CHECKOUT, key, PATH, body);
    }
}
