package com.shopmcp.payment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.shopmcp.payment.PaymentFixtures;
import com.shopmcp.payment.client.PaymentProvider;
import com.shopmcp.payment.client.dto.RefundCommand;
import com.shopmcp.payment.client.dto.RefundResult;
import com.shopmcp.payment.entity.Payment;
import com.shopmcp.payment.entity.PaymentStatus;
import com.shopmcp.payment.entity.Refund;
import com.shopmcp.payment.exception.ErrorCode;
import com.shopmcp.payment.exception.PaymentNotFoundException;
import com.shopmcp.payment.exception.RefundNotAllowedException;
import com.shopmcp.payment.exception.ShopException;
import com.shopmcp.payment.mapper.PaymentMapper;
import com.shopmcp.payment.repository.PaymentRepository;
import com.shopmcp.payment.repository.RefundRepository;
import com.shopmcp.payment.repository.RefundWriteResult;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Clock;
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
class RefundServiceTest {

    private static final Clock CLOCK = Clock.fixed(PaymentFixtures.REFUNDED_AT, ZoneOffset.UTC);

    @Mock
    private PaymentRepository paymentRepository;

    @Mock
    private RefundRepository refundRepository;

    @Mock
    private PaymentProvider provider;

    private SimpleMeterRegistry registry;
    private RefundService service;

    @BeforeEach
    void setUp() {
        registry = new SimpleMeterRegistry();
        service = new RefundService(paymentRepository, refundRepository, provider, new PaymentMapper(),
                new PaymentMetrics(registry), CLOCK);
    }

    @Test
    void fullRefundOfSucceededPaymentIsRecorded() {
        Payment payment = PaymentFixtures.succeededPayment();
        when(refundRepository.findByIdempotencyKey(PaymentFixtures.REFUND_KEY)).thenReturn(Mono.empty());
        when(paymentRepository.findById(PaymentFixtures.PAYMENT_ID)).thenReturn(Mono.just(payment));
        ArgumentCaptor<RefundCommand> command = ArgumentCaptor.forClass(RefundCommand.class);
        when(provider.refund(command.capture()))
                .thenReturn(Mono.just(new RefundResult(PaymentFixtures.REFUND_REFERENCE)));
        ArgumentCaptor<Refund> refund = ArgumentCaptor.forClass(Refund.class);
        when(refundRepository.recordRefund(refund.capture())).thenAnswer(invocation -> {
            Refund written = invocation.getArgument(0);
            return Mono.just(new RefundWriteResult.Recorded(payment.refunded(written.amount(), written.createdAt())));
        });

        StepVerifier.create(service.refund(PaymentFixtures.PAYMENT_ID,
                        PaymentFixtures.refundRequest(PaymentFixtures.AMOUNT)))
                .assertNext(dto -> {
                    assertThat(dto.status()).isEqualTo(PaymentStatus.REFUNDED);
                    assertThat(dto.id()).isEqualTo(PaymentFixtures.PAYMENT_ID);
                })
                .verifyComplete();

        assertThat(command.getValue().paymentProviderReference()).isEqualTo(PaymentFixtures.CHARGE_REFERENCE);
        assertThat(command.getValue().idempotencyKey()).isEqualTo(PaymentFixtures.REFUND_KEY);
        assertThat(refund.getValue().paymentId()).isEqualTo(PaymentFixtures.PAYMENT_ID);
        assertThat(refund.getValue().providerReference()).isEqualTo(PaymentFixtures.REFUND_REFERENCE);
        assertThat(refund.getValue().createdAt()).isEqualTo(PaymentFixtures.REFUNDED_AT);
        assertThat(registry.counter(PaymentMetrics.REFUNDS).count()).isEqualTo(1.0);
    }

    @Test
    void sameKeyForSamePaymentReplaysTheCurrentPayment() {
        when(refundRepository.findByIdempotencyKey(PaymentFixtures.REFUND_KEY))
                .thenReturn(Mono.just(PaymentFixtures.refund(PaymentFixtures.PAYMENT_ID)));
        when(paymentRepository.findById(PaymentFixtures.PAYMENT_ID))
                .thenReturn(Mono.just(PaymentFixtures.refundedPayment()));

        StepVerifier.create(service.refund(PaymentFixtures.PAYMENT_ID,
                        PaymentFixtures.refundRequest(PaymentFixtures.AMOUNT)))
                .assertNext(dto -> assertThat(dto.status()).isEqualTo(PaymentStatus.REFUNDED))
                .verifyComplete();
        verifyNoInteractions(provider);
        verify(refundRepository, never()).recordRefund(any());
        assertThat(registry.counter(PaymentMetrics.REFUNDS).count()).isZero();
    }

    @Test
    void sameKeyForAnotherPaymentIsRejected() {
        when(refundRepository.findByIdempotencyKey(PaymentFixtures.REFUND_KEY))
                .thenReturn(Mono.just(PaymentFixtures.refund(PaymentFixtures.OTHER_PAYMENT_ID)));

        StepVerifier.create(service.refund(PaymentFixtures.PAYMENT_ID,
                        PaymentFixtures.refundRequest(PaymentFixtures.AMOUNT)))
                .expectErrorSatisfies(error -> assertThat(((ShopException) error).getCode())
                        .isEqualTo(ErrorCode.IDEMPOTENCY_KEY_REUSED.name()))
                .verify();
        verifyNoInteractions(provider);
    }

    @Test
    void unknownPaymentIsNotFound() {
        when(refundRepository.findByIdempotencyKey(PaymentFixtures.REFUND_KEY)).thenReturn(Mono.empty());
        when(paymentRepository.findById(PaymentFixtures.PAYMENT_ID)).thenReturn(Mono.empty());

        StepVerifier.create(service.refund(PaymentFixtures.PAYMENT_ID,
                        PaymentFixtures.refundRequest(PaymentFixtures.AMOUNT)))
                .expectError(PaymentNotFoundException.class)
                .verify();
    }

    @Test
    void failedPaymentCannotBeRefunded() {
        assertRejected(PaymentFixtures.failedPayment(), PaymentFixtures.AMOUNT,
                "Only SUCCEEDED payments can be refunded.");
    }

    @Test
    void refundedPaymentCannotBeRefundedAgainWithAnotherKey() {
        assertRejected(PaymentFixtures.refundedPayment(), PaymentFixtures.AMOUNT, "has already been refunded.");
    }

    @Test
    void partialRefundIsNotAllowed() {
        assertRejected(PaymentFixtures.succeededPayment(), new BigDecimal("1000.00"),
                "Refund amount 1000.00 must equal the refundable amount 2647.00 (full refunds only).");
    }

    @Test
    void losingAConcurrentRefundWithAnotherKeyIsAConflict() {
        stubProviderPath(PaymentFixtures.succeededPayment());
        when(refundRepository.recordRefund(any()))
                .thenReturn(Mono.just(new RefundWriteResult.Rejected(PaymentFixtures.refundedPayment())));

        StepVerifier.create(service.refund(PaymentFixtures.PAYMENT_ID,
                        PaymentFixtures.refundRequest(PaymentFixtures.AMOUNT)))
                .expectErrorSatisfies(error -> assertThat(error)
                        .isInstanceOf(RefundNotAllowedException.class)
                        .hasMessageContaining("has already been refunded."))
                .verify();
        assertThat(registry.counter(PaymentMetrics.REFUNDS).count()).isZero();
    }

    @Test
    void losingAConcurrentRefundWithTheSameKeyReplays() {
        when(refundRepository.findByIdempotencyKey(PaymentFixtures.REFUND_KEY)).thenReturn(Mono.empty());
        when(paymentRepository.findById(PaymentFixtures.PAYMENT_ID))
                .thenReturn(Mono.just(PaymentFixtures.succeededPayment()),
                        Mono.just(PaymentFixtures.refundedPayment()));
        when(provider.refund(any())).thenReturn(Mono.just(new RefundResult(PaymentFixtures.REFUND_REFERENCE)));
        when(refundRepository.recordRefund(any()))
                .thenReturn(Mono.just(new RefundWriteResult.Replayed(PaymentFixtures.PAYMENT_ID)));

        StepVerifier.create(service.refund(PaymentFixtures.PAYMENT_ID,
                        PaymentFixtures.refundRequest(PaymentFixtures.AMOUNT)))
                .assertNext(dto -> assertThat(dto.status()).isEqualTo(PaymentStatus.REFUNDED))
                .verifyComplete();
        assertThat(registry.counter(PaymentMetrics.REFUNDS).count()).isZero();
    }

    private void assertRejected(Payment payment, BigDecimal amount, String detail) {
        when(refundRepository.findByIdempotencyKey(PaymentFixtures.REFUND_KEY)).thenReturn(Mono.empty());
        when(paymentRepository.findById(PaymentFixtures.PAYMENT_ID)).thenReturn(Mono.just(payment));

        StepVerifier.create(service.refund(PaymentFixtures.PAYMENT_ID, PaymentFixtures.refundRequest(amount)))
                .expectErrorSatisfies(error -> {
                    assertThat(error).isInstanceOf(RefundNotAllowedException.class).hasMessageContaining(detail);
                    assertThat(((ShopException) error).getCode()).isEqualTo(RefundNotAllowedException.CODE);
                    assertThat(((ShopException) error).getStatus().value()).isEqualTo(409);
                })
                .verify();
        verifyNoInteractions(provider);
    }

    private void stubProviderPath(Payment payment) {
        when(refundRepository.findByIdempotencyKey(PaymentFixtures.REFUND_KEY)).thenReturn(Mono.empty());
        when(paymentRepository.findById(PaymentFixtures.PAYMENT_ID)).thenReturn(Mono.just(payment));
        when(provider.refund(any())).thenReturn(Mono.just(new RefundResult(PaymentFixtures.REFUND_REFERENCE)));
    }
}
