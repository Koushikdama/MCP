package com.shopmcp.payment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.shopmcp.payment.PaymentFixtures;
import com.shopmcp.payment.client.MockPaymentProvider;
import com.shopmcp.payment.client.PaymentProvider;
import com.shopmcp.payment.client.ProviderReferenceGenerator;
import com.shopmcp.payment.client.dto.ChargeCommand;
import com.shopmcp.payment.client.dto.ChargeResult;
import com.shopmcp.payment.config.PaymentProperties;
import com.shopmcp.payment.dto.request.ChargePaymentRequest;
import com.shopmcp.payment.entity.CardBrand;
import com.shopmcp.payment.entity.Payment;
import com.shopmcp.payment.entity.PaymentFailureCode;
import com.shopmcp.payment.entity.PaymentMethod;
import com.shopmcp.payment.entity.PaymentStatus;
import com.shopmcp.payment.exception.ErrorCode;
import com.shopmcp.payment.exception.IdempotencyKeyReusedException;
import com.shopmcp.payment.exception.InvalidPaymentDetailsException;
import com.shopmcp.payment.exception.ShopException;
import com.shopmcp.payment.mapper.PaymentMapper;
import com.shopmcp.payment.repository.PaymentInsertResult;
import com.shopmcp.payment.repository.PaymentRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@ExtendWith(MockitoExtension.class)
class PaymentServiceTest {

    private static final Clock CLOCK = Clock.fixed(PaymentFixtures.CREATED_AT, ZoneOffset.UTC);

    @Mock
    private PaymentRepository paymentRepository;

    @Mock
    private PaymentProvider provider;

    private SimpleMeterRegistry registry;
    private PaymentService service;

    @BeforeEach
    void setUp() {
        registry = new SimpleMeterRegistry();
        service = newService(provider);
    }

    @Test
    void successfulChargeIsInsertedAndReportedAsCreated() {
        when(paymentRepository.findByIdempotencyKey(PaymentFixtures.PAY_KEY)).thenReturn(Mono.empty());
        when(provider.charge(any())).thenReturn(Mono.just(
                ChargeResult.approved(PaymentFixtures.CHARGE_REFERENCE, CardBrand.VISA, "4242")));
        ArgumentCaptor<Payment> inserted = insertsAsCreated();

        StepVerifier.create(service.charge(PaymentFixtures.cardRequest("tok_visa")))
                .assertNext(outcome -> {
                    assertThat(outcome.created()).isTrue();
                    assertThat(outcome.payment().status()).isEqualTo(PaymentStatus.SUCCEEDED);
                    assertThat(outcome.payment().amount()).isEqualByComparingTo(PaymentFixtures.AMOUNT);
                    assertThat(outcome.payment().providerReference()).isEqualTo(PaymentFixtures.CHARGE_REFERENCE);
                    assertThat(outcome.payment().createdAt()).isEqualTo(PaymentFixtures.CREATED_AT);
                    assertThat(outcome.payment().failureCode()).isNull();
                })
                .verifyComplete();

        Payment payment = inserted.getValue();
        assertThat(payment.cardBrand()).isEqualTo(CardBrand.VISA);
        assertThat(payment.cardLast4()).isEqualTo("4242");
        assertThat(payment.upiIdMasked()).isNull();
        assertThat(payment.refundedAmount()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(payment.idempotencyKey()).isEqualTo(PaymentFixtures.PAY_KEY);
        assertThat(registry.counter(PaymentMetrics.SUCCEEDED).count()).isEqualTo(1.0);
    }

    @Test
    void declineIsACreatedFailedPaymentNotAnError() {
        when(paymentRepository.findByIdempotencyKey(PaymentFixtures.PAY_KEY)).thenReturn(Mono.empty());
        when(provider.charge(any())).thenReturn(Mono.just(
                ChargeResult.declined(PaymentFixtures.CHARGE_REFERENCE, PaymentFailureCode.CARD_DECLINED)));
        insertsAsCreated();

        StepVerifier.create(service.charge(PaymentFixtures.cardRequest("tok_fail")))
                .assertNext(outcome -> {
                    assertThat(outcome.created()).isTrue();
                    assertThat(outcome.payment().status()).isEqualTo(PaymentStatus.FAILED);
                    assertThat(outcome.payment().failureCode()).isEqualTo(PaymentFailureCode.CARD_DECLINED);
                    assertThat(outcome.payment().failureReason())
                            .isEqualTo("The card was declined by the issuing bank.");
                })
                .verifyComplete();

        assertThat(registry.counter(PaymentMetrics.FAILED, PaymentMetrics.FAILURE_CODE_TAG,
                PaymentFailureCode.CARD_DECLINED.name()).count()).isEqualTo(1.0);
        assertThat(registry.counter(PaymentMetrics.SUCCEEDED).count()).isZero();
    }

    @Test
    void upiChargeStoresOnlyTheMaskedIdAndSendsOnlyTheUpiId() {
        when(paymentRepository.findByIdempotencyKey(PaymentFixtures.PAY_KEY)).thenReturn(Mono.empty());
        ArgumentCaptor<ChargeCommand> command = ArgumentCaptor.forClass(ChargeCommand.class);
        when(provider.charge(command.capture())).thenReturn(Mono.just(
                ChargeResult.approved(PaymentFixtures.CHARGE_REFERENCE, null, null)));
        ArgumentCaptor<Payment> inserted = insertsAsCreated();

        StepVerifier.create(service.charge(PaymentFixtures.upiRequest("asha.rao@okicici")))
                .assertNext(outcome -> assertThat(outcome.payment().method()).isEqualTo(PaymentMethod.UPI))
                .verifyComplete();

        assertThat(command.getValue().upiId()).isEqualTo("asha.rao@okicici");
        assertThat(command.getValue().cardToken()).isNull();
        assertThat(command.getValue().idempotencyKey()).isEqualTo(PaymentFixtures.PAY_KEY);
        assertThat(inserted.getValue().upiIdMasked()).isEqualTo("as****@okicici");
        assertThat(inserted.getValue().toString()).doesNotContain("asha.rao@okicici", "tok_visa");
    }

    @Test
    void sameKeyAndFingerprintReplaysWithoutCallingTheProvider() {
        Payment existing = PaymentFixtures.failedPayment();
        when(paymentRepository.findByIdempotencyKey(PaymentFixtures.PAY_KEY)).thenReturn(Mono.just(existing));
        ChargePaymentRequest request = new ChargePaymentRequest(PaymentFixtures.ORDER_ID, PaymentFixtures.USER_A,
                new BigDecimal("2647.0"), PaymentFixtures.INR, PaymentMethod.CARD, "tok_visa", null,
                PaymentFixtures.PAY_KEY);

        StepVerifier.create(service.charge(request))
                .assertNext(outcome -> {
                    assertThat(outcome.created()).isFalse();
                    assertThat(outcome.payment().id()).isEqualTo(existing.id());
                    assertThat(outcome.payment().status()).isEqualTo(PaymentStatus.FAILED);
                })
                .verifyComplete();

        verifyNoInteractions(provider);
        verify(paymentRepository, never()).insertIfAbsent(any());
        assertThat(registry.find(PaymentMetrics.FAILED).counter()).isNull();
    }

    @Test
    void sameKeyWithDifferentAmountIsRejected() {
        when(paymentRepository.findByIdempotencyKey(PaymentFixtures.PAY_KEY))
                .thenReturn(Mono.just(PaymentFixtures.succeededPayment()));
        ChargePaymentRequest request = new ChargePaymentRequest(PaymentFixtures.ORDER_ID, PaymentFixtures.USER_A,
                new BigDecimal("2500.00"), PaymentFixtures.INR, PaymentMethod.CARD, "tok_visa", null,
                PaymentFixtures.PAY_KEY);

        StepVerifier.create(service.charge(request))
                .expectErrorSatisfies(error -> assertThat(error)
                        .isInstanceOf(IdempotencyKeyReusedException.class)
                        .extracting(e -> ((ShopException) e).getCode())
                        .isEqualTo(ErrorCode.IDEMPOTENCY_KEY_REUSED.name()))
                .verify();
        verifyNoInteractions(provider);
    }

    @Test
    void invalidDetailsNeverReachRepositoryOrProvider() {
        StepVerifier.create(service.charge(PaymentFixtures.cardRequest("4111111111111111")))
                .expectError(InvalidPaymentDetailsException.class)
                .verify();
        verifyNoInteractions(paymentRepository, provider);
    }

    @Test
    void losingAConcurrentInsertReplaysTheWinner() {
        Payment winner = PaymentFixtures.succeededPayment();
        when(paymentRepository.findByIdempotencyKey(PaymentFixtures.PAY_KEY)).thenReturn(Mono.empty());
        when(provider.charge(any())).thenReturn(Mono.just(
                ChargeResult.approved("MOCK-3RW8KC", CardBrand.VISA, "4242")));
        when(paymentRepository.insertIfAbsent(any())).thenReturn(Mono.just(PaymentInsertResult.existing(winner)));

        StepVerifier.create(service.charge(PaymentFixtures.cardRequest("tok_visa")))
                .assertNext(outcome -> {
                    assertThat(outcome.created()).isFalse();
                    assertThat(outcome.payment().id()).isEqualTo(winner.id());
                    assertThat(outcome.payment().providerReference()).isEqualTo(PaymentFixtures.CHARGE_REFERENCE);
                })
                .verifyComplete();
        assertThat(registry.counter(PaymentMetrics.SUCCEEDED).count()).isZero();
    }

    @Test
    void slowTokenCompletesAfterTheSlowLatencyInVirtualTime() {
        PaymentService slowService = newService(new MockPaymentProvider(
                new PaymentProperties("mock", new PaymentProperties.Mock(Duration.ofMillis(300),
                        Duration.ofSeconds(6))), new ProviderReferenceGenerator()));
        when(paymentRepository.findByIdempotencyKey(PaymentFixtures.PAY_KEY)).thenReturn(Mono.empty());
        insertsAsCreated();

        StepVerifier.withVirtualTime(() -> slowService.charge(PaymentFixtures.cardRequest("tok_slow")))
                .expectSubscription()
                .expectNoEvent(Duration.ofSeconds(5))
                .thenAwait(Duration.ofSeconds(1))
                .assertNext(outcome -> {
                    assertThat(outcome.created()).isTrue();
                    assertThat(outcome.payment().status()).isEqualTo(PaymentStatus.SUCCEEDED);
                })
                .verifyComplete();
    }

    private ArgumentCaptor<Payment> insertsAsCreated() {
        ArgumentCaptor<Payment> captor = ArgumentCaptor.forClass(Payment.class);
        when(paymentRepository.insertIfAbsent(captor.capture()))
                .thenAnswer(invocation -> Mono.just(PaymentInsertResult.created(invocation.getArgument(0))));
        return captor;
    }

    private PaymentService newService(PaymentProvider paymentProvider) {
        return new PaymentService(new PaymentDetailsValidator(), new UpiMasker(), paymentRepository, paymentProvider,
                new PaymentMapper(), new PaymentMetrics(registry), CLOCK);
    }
}
