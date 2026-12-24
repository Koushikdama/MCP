package com.shopmcp.payment.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.shopmcp.payment.GatewayUsers;
import com.shopmcp.payment.dto.request.ChargePaymentRequest;
import com.shopmcp.payment.dto.request.RefundPaymentRequest;
import com.shopmcp.payment.entity.Payment;
import com.shopmcp.payment.entity.PaymentMethod;
import com.shopmcp.payment.entity.PaymentStatus;
import com.shopmcp.payment.exception.RefundNotAllowedException;
import com.shopmcp.payment.repository.PaymentInsertResult;
import com.shopmcp.payment.repository.PaymentQueryRepository;
import com.shopmcp.payment.repository.PaymentRepository;
import com.shopmcp.payment.repository.PaymentSearchCriteria;
import com.shopmcp.payment.repository.RefundRepository;
import com.shopmcp.payment.service.ChargeOutcome;
import com.shopmcp.payment.service.PaymentService;
import com.shopmcp.payment.service.RefundService;
import com.shopmcp.payment.util.Ids;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@SpringBootTest(properties = {"shopmcp.payment.mock.latency=20ms", "shopmcp.payment.mock.slow-latency=50ms"})
@AutoConfigureWebTestClient
@EnabledIfEnvironmentVariable(named = "FIRESTORE_EMULATOR_HOST", matches = ".+")
class PaymentFirestoreIntegrationTest {

    private static final String EMULATOR_HOST = "FIRESTORE_EMULATOR_HOST";
    private static final String PROJECT_ID = "demo-payment-service-it";
    private static final String USER_A = "3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22";
    private static final String USER_B = "8d4e2f1a-6b3c-4d5e-a7f8-9b0c1d2e3f4a";
    private static final String SUPPORT_AGENT = "5a1c9e7b-2d4f-4b6a-8c3e-1f0a9b8c7d6e";
    private static final String READ_OWN = "payments:read:own";
    private static final Caller USER_A_CALLER = new Caller(USER_A, List.of("USER"), List.of(READ_OWN));
    private static final Caller USER_B_CALLER = new Caller(USER_B, List.of("USER"), List.of(READ_OWN));
    private static final Caller SUPPORT_CALLER = new Caller(SUPPORT_AGENT, List.of("USER", "SUPPORT_AGENT"),
            List.of("payments:read"));
    private static final BigDecimal AMOUNT = new BigDecimal("2647.00");
    private static final String REASON = "Order cancelled by customer (USER_REQUESTED)";
    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private static final int CONCURRENT_CALLS = 4;
    private static final ParameterizedTypeReference<Map<String, Object>> MAP = new ParameterizedTypeReference<>() {
    };

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private PaymentService paymentService;

    @Autowired
    private RefundService refundService;

    @Autowired
    private PaymentRepository paymentRepository;

    @Autowired
    private RefundRepository refundRepository;

    @Autowired
    private PaymentQueryRepository queryRepository;

    @DynamicPropertySource
    static void firestore(DynamicPropertyRegistry registry) {
        registry.add("shopmcp.firebase.emulator-host", () -> System.getenv(EMULATOR_HOST));
        registry.add("shopmcp.firebase.project-id", () -> PROJECT_ID);
    }

    @Test
    void chargeIsReplayedAndOnlyItsOwnerCanReadIt() {
        String orderId = Ids.newId();
        String key = payKey(orderId);
        String body = chargeBody(orderId, USER_A, "2647.00", "CARD", "\"cardToken\":\"tok_visa\"", key);

        Map<String, Object> created = postCharge(body).expectStatus().isCreated()
                .expectHeader().valueMatches(HttpHeaders.LOCATION, "^/api/payments/[0-9a-f-]{36}$")
                .expectBody(MAP).returnResult().getResponseBody();
        String paymentId = String.valueOf(Objects.requireNonNull(created).get("id"));
        assertThat(created).containsEntry("status", "SUCCEEDED").doesNotContainKey("cardBrand");

        Map<String, Object> replayed = postCharge(body).expectStatus().isOk()
                .expectHeader().doesNotExist(HttpHeaders.LOCATION)
                .expectBody(MAP).returnResult().getResponseBody();
        assertThat(replayed).isEqualTo(created);

        postCharge(chargeBody(orderId, USER_A, "2500.00", "CARD", "\"cardToken\":\"tok_visa\"", key))
                .expectStatus().isEqualTo(422)
                .expectBody().jsonPath("$.code").isEqualTo("IDEMPOTENCY_KEY_REUSED");

        get("/api/payments/" + paymentId, USER_A_CALLER).expectStatus().isOk()
                .expectBody()
                .jsonPath("$.id").isEqualTo(paymentId)
                .jsonPath("$.cardBrand").isEqualTo("VISA")
                .jsonPath("$.cardLast4").isEqualTo("4242")
                .jsonPath("$.refundedAmount").isEqualTo(0.0)
                .jsonPath("$.refunds").isEmpty()
                .jsonPath("$.userId").doesNotExist();

        get("/api/payments/" + paymentId, USER_B_CALLER).expectStatus().isNotFound()
                .expectBody().jsonPath("$.code").isEqualTo("PAYMENT_NOT_FOUND");

        get("/api/payments/" + paymentId, SUPPORT_CALLER).expectStatus().isOk()
                .expectBody()
                .jsonPath("$.id").isEqualTo(paymentId)
                .jsonPath("$.userId").isEqualTo(USER_A);

        get("/api/payments?orderId=" + orderId, USER_B_CALLER).expectStatus().isOk()
                .expectBody()
                .jsonPath("$.content").isEmpty()
                .jsonPath("$.totalElements").isEqualTo(0);

        get("/api/payments?orderId=" + orderId, USER_A_CALLER).expectStatus().isOk()
                .expectBody()
                .jsonPath("$.content.length()").isEqualTo(1)
                .jsonPath("$.content[0].id").isEqualTo(paymentId)
                .jsonPath("$.content[0].userId").doesNotExist()
                .jsonPath("$.totalElements").isEqualTo(1);
    }

    @Test
    void concurrentChargesWithTheSameKeyCreateOnePayment() {
        String orderId = Ids.newId();
        ChargePaymentRequest request = new ChargePaymentRequest(orderId, USER_A, AMOUNT, "INR", PaymentMethod.CARD,
                "tok_visa", null, payKey(orderId));

        StepVerifier.create(Flux.range(0, CONCURRENT_CALLS)
                        .flatMap(attempt -> paymentService.charge(request))
                        .collectList())
                .assertNext(outcomes -> {
                    assertThat(outcomes).hasSize(CONCURRENT_CALLS);
                    assertThat(outcomes.stream().filter(ChargeOutcome::created).count()).isEqualTo(1);
                    assertThat(outcomes.stream().map(outcome -> outcome.payment().id()).distinct()).hasSize(1);
                })
                .expectComplete()
                .verify(TIMEOUT);

        StepVerifier.create(queryRepository.count(new PaymentSearchCriteria(null, orderId, null, null, null)))
                .expectNext(1L)
                .expectComplete()
                .verify(TIMEOUT);
    }

    @Test
    void concurrentInsertsWithTheSameKeyKeepTheFirstPayment() {
        String orderId = Ids.newId();
        String key = payKey(orderId);

        StepVerifier.create(Flux.range(0, CONCURRENT_CALLS)
                        .flatMap(attempt -> paymentRepository.insertIfAbsent(newPayment(orderId, key)))
                        .collectList())
                .assertNext(results -> {
                    assertThat(results.stream().filter(PaymentInsertResult::created).count()).isEqualTo(1);
                    assertThat(results.stream().map(result -> result.payment().id()).distinct()).hasSize(1);
                })
                .expectComplete()
                .verify(TIMEOUT);

        StepVerifier.create(paymentRepository.findByIdempotencyKey(key).map(Payment::orderId))
                .expectNext(orderId)
                .expectComplete()
                .verify(TIMEOUT);
    }

    @Test
    void refundIsRecordedOnceAndFollowsTheRules() {
        String orderId = Ids.newId();
        String paymentId = chargeId(orderId, USER_A, "2647.00", "\"cardToken\":\"tok_mastercard\"");
        String refundKey = "refund:" + orderId;
        String refundBody = refundBody("2647.00", refundKey);

        postRefund(paymentId, refundBody("2647.01", refundKey)).expectStatus().isEqualTo(409)
                .expectBody().jsonPath("$.code").isEqualTo("REFUND_NOT_ALLOWED");

        postRefund(paymentId, refundBody).expectStatus().isOk()
                .expectBody().jsonPath("$.status").isEqualTo("REFUNDED");
        postRefund(paymentId, refundBody).expectStatus().isOk()
                .expectBody().jsonPath("$.status").isEqualTo("REFUNDED");
        postRefund(paymentId, refundBody("2647.00", "refund:" + Ids.newId())).expectStatus().isEqualTo(409)
                .expectBody()
                .jsonPath("$.code").isEqualTo("REFUND_NOT_ALLOWED")
                .jsonPath("$.detail").isEqualTo("Payment " + paymentId + " has already been refunded.");

        String otherPaymentId = chargeId(Ids.newId(), USER_A, "10.00", "\"cardToken\":\"tok_visa\"");
        postRefund(otherPaymentId, refundBody("10.00", refundKey)).expectStatus().isEqualTo(422)
                .expectBody().jsonPath("$.code").isEqualTo("IDEMPOTENCY_KEY_REUSED");

        postRefund(Ids.newId(), refundBody("10.00", "refund:" + Ids.newId())).expectStatus().isNotFound()
                .expectBody().jsonPath("$.code").isEqualTo("PAYMENT_NOT_FOUND");

        get("/api/payments/" + paymentId, USER_A_CALLER).expectStatus().isOk()
                .expectBody()
                .jsonPath("$.status").isEqualTo("REFUNDED")
                .jsonPath("$.refundedAmount").isEqualTo(2647.0)
                .jsonPath("$.refundedAt").exists()
                .jsonPath("$.refunds.length()").isEqualTo(1)
                .jsonPath("$.refunds[0].reason").isEqualTo(REASON)
                .jsonPath("$.refunds[0].providerReference").value(reference ->
                        assertThat(String.valueOf(reference)).matches("^MOCKRF-[0-9A-HJKMNP-TV-Z]{6}$"))
                .jsonPath("$.refunds[0].idempotencyKey").doesNotExist();
    }

    @Test
    void partialRefundsNeverExceedThePayment() {
        String paymentId = chargeId(Ids.newId(), USER_A, "100.00", "\"cardToken\":\"tok_visa\"");

        postRefund(paymentId, refundBody("30.00", "refund:return:1" + paymentId)).expectStatus().isOk()
                .expectBody().jsonPath("$.status").isEqualTo("SUCCEEDED");
        Long recorded = Flux.range(0, CONCURRENT_CALLS)
                .flatMap(attempt -> refundService.refund(paymentId, new RefundPaymentRequest(new BigDecimal("40.00"),
                                REASON, "refund:return:c" + attempt + paymentId))
                        .onErrorResume(RefundNotAllowedException.class, error -> Mono.empty()))
                .count().block(TIMEOUT);
        assertThat(recorded).isEqualTo(1);
        postRefund(paymentId, refundBody("30.00", "refund:return:3" + paymentId)).expectStatus().isOk()
                .expectBody().jsonPath("$.status").isEqualTo("REFUNDED");
        get("/api/payments/" + paymentId, USER_A_CALLER).expectBody()
                .jsonPath("$.refundedAmount").isEqualTo(100.0)
                .jsonPath("$.refunds.length()").isEqualTo(3);
    }

    @Test
    void concurrentRefundsWithTheSameKeyRecordOneRefund() {
        String orderId = Ids.newId();
        String paymentId = chargeId(orderId, USER_A, "2647.00", "\"cardToken\":\"tok_visa\"");
        RefundPaymentRequest request = new RefundPaymentRequest(AMOUNT, REASON, "refund:" + orderId);

        StepVerifier.create(Flux.range(0, CONCURRENT_CALLS)
                        .flatMap(attempt -> refundService.refund(paymentId, request))
                        .collectList())
                .assertNext(results -> assertThat(results)
                        .hasSize(CONCURRENT_CALLS)
                        .allSatisfy(dto -> assertThat(dto.status()).isEqualTo(PaymentStatus.REFUNDED)))
                .expectComplete()
                .verify(TIMEOUT);

        StepVerifier.create(refundRepository.findByPaymentIdIn(List.of(paymentId)).count())
                .expectNext(1L)
                .expectComplete()
                .verify(TIMEOUT);
    }

    @Test
    void declinedUpiChargeIsStoredMaskedAndCannotBeRefunded() {
        String orderId = Ids.newId();
        Map<String, Object> created = postCharge(chargeBody(orderId, USER_A, "1299.00", "UPI",
                        "\"upiId\":\"fail@upi\"", payKey(orderId)))
                .expectStatus().isCreated()
                .expectBody(MAP).returnResult().getResponseBody();
        assertThat(created).containsEntry("status", "FAILED").containsEntry("failureCode", "UPI_DECLINED");
        String paymentId = String.valueOf(Objects.requireNonNull(created).get("id"));

        get("/api/payments/" + paymentId, USER_A_CALLER).expectStatus().isOk()
                .expectBody()
                .jsonPath("$.upiIdMasked").isEqualTo("fa****@upi")
                .jsonPath("$.failureReason").isEqualTo("The UPI payment was declined by the payer's bank.");

        postRefund(paymentId, refundBody("1299.00", "refund:" + orderId)).expectStatus().isEqualTo(409)
                .expectBody()
                .jsonPath("$.detail").isEqualTo("Payment " + paymentId
                        + " is FAILED. Only SUCCEEDED payments can be refunded.");
    }

    @Test
    void ledgerFiltersSortsAndPagesWithPaymentsRead() {
        String userId = Ids.newId();
        Instant before = Instant.now().minus(1, ChronoUnit.MINUTES);
        chargeId(Ids.newId(), userId, "100.00", "\"cardToken\":\"tok_visa\"");
        chargeId(Ids.newId(), userId, "300.00", "\"cardToken\":\"tok_fail\"");
        chargeId(Ids.newId(), userId, "200.00", "\"cardToken\":\"tok_visa\"");
        Instant after = Instant.now().plus(1, ChronoUnit.MINUTES);

        get("/api/payments?userId=" + userId + "&sort=amount,desc", SUPPORT_CALLER).expectStatus().isOk()
                .expectBody()
                .jsonPath("$.totalElements").isEqualTo(3)
                .jsonPath("$.content[0].amount").isEqualTo(300.0)
                .jsonPath("$.content[1].amount").isEqualTo(200.0)
                .jsonPath("$.content[2].amount").isEqualTo(100.0)
                .jsonPath("$.content[0].userId").isEqualTo(userId);

        get("/api/payments?userId=" + userId + "&status=FAILED", SUPPORT_CALLER).expectStatus().isOk()
                .expectBody()
                .jsonPath("$.totalElements").isEqualTo(1)
                .jsonPath("$.content[0].failureCode").isEqualTo("CARD_DECLINED");

        get("/api/payments?userId=" + userId + "&from=" + before + "&to=" + after
                + "&sort=amount,asc&size=2&page=1", SUPPORT_CALLER).expectStatus().isOk()
                .expectBody()
                .jsonPath("$.totalElements").isEqualTo(3)
                .jsonPath("$.totalPages").isEqualTo(2)
                .jsonPath("$.content.length()").isEqualTo(1)
                .jsonPath("$.content[0].amount").isEqualTo(300.0);

        get("/api/payments?userId=" + userId + "&to=" + before, SUPPORT_CALLER).expectStatus().isOk()
                .expectBody().jsonPath("$.totalElements").isEqualTo(0);

        get("/api/payments?userId=" + userId, USER_A_CALLER).expectStatus().isBadRequest()
                .expectBody().jsonPath("$.errors[0].field").isEqualTo("orderId");
    }

    private String chargeId(String orderId, String userId, String amount, String instrument) {
        Map<String, Object> created = postCharge(chargeBody(orderId, userId, amount, "CARD", instrument,
                payKey(orderId)))
                .expectStatus().isCreated()
                .expectBody(MAP).returnResult().getResponseBody();
        return String.valueOf(Objects.requireNonNull(created).get("id"));
    }

    private WebTestClient.ResponseSpec postCharge(String body) {
        return webTestClient.post().uri("/internal/payments")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange();
    }

    private WebTestClient.ResponseSpec postRefund(String paymentId, String body) {
        return webTestClient.post().uri("/internal/payments/{paymentId}/refunds", paymentId)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange();
    }

    private WebTestClient.ResponseSpec get(String uri, Caller caller) {
        return webTestClient.get().uri(uri)
                .headers(GatewayUsers.headers(caller.userId(), caller.roles(), caller.permissions()))
                .exchange();
    }

    private static String chargeBody(String orderId, String userId, String amount, String method,
                                     String instrument, String key) {
        return "{\"orderId\":\"" + orderId + "\",\"userId\":\"" + userId + "\",\"amount\":" + amount
                + ",\"currency\":\"INR\",\"method\":\"" + method + "\"," + instrument
                + ",\"idempotencyKey\":\"" + key + "\"}";
    }

    private static String refundBody(String amount, String key) {
        return "{\"amount\":" + amount + ",\"reason\":\"" + REASON + "\",\"idempotencyKey\":\"" + key + "\"}";
    }

    private static String payKey(String orderId) {
        return "pay:" + orderId + ":" + Ids.newId();
    }

    private static Payment newPayment(String orderId, String key) {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        return new Payment(Ids.newId(), orderId, USER_A, AMOUNT, "INR", PaymentMethod.CARD, PaymentStatus.SUCCEEDED,
                null, null, "MOCK-AAAAAA", null, null, null, key, new BigDecimal("0.00"), null, now, now, 0L);
    }

    private record Caller(String userId, List<String> roles, List<String> permissions) {
    }
}
