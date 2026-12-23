package com.shopmcp.payment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.shopmcp.payment.PaymentFixtures;
import com.shopmcp.payment.dto.request.PaymentSearchRequest;
import com.shopmcp.payment.entity.PaymentStatus;
import com.shopmcp.payment.exception.PaymentNotFoundException;
import com.shopmcp.payment.mapper.PaymentMapper;
import com.shopmcp.payment.repository.PaymentQueryRepository;
import com.shopmcp.payment.repository.PaymentRepository;
import com.shopmcp.payment.repository.PaymentSearchCriteria;
import com.shopmcp.payment.repository.RefundRepository;
import com.shopmcp.payment.web.PageQuery;
import com.shopmcp.payment.web.SortQuery;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@ExtendWith(MockitoExtension.class)
class PaymentQueryServiceTest {

    @Mock
    private PaymentRepository paymentRepository;

    @Mock
    private RefundRepository refundRepository;

    @Mock
    private PaymentQueryRepository queryRepository;

    private PaymentQueryService service;

    @BeforeEach
    void setUp() {
        service = new PaymentQueryService(paymentRepository, refundRepository, queryRepository, new PaymentMapper());
    }

    @Test
    void anotherUsersPaymentIsNotFound() {
        when(paymentRepository.findByIdAndUserId(PaymentFixtures.PAYMENT_ID, PaymentFixtures.USER_B))
                .thenReturn(Mono.empty());

        StepVerifier.create(service.findOwnById(PaymentFixtures.USER_B, PaymentFixtures.PAYMENT_ID))
                .expectErrorSatisfies(error -> assertThat(error)
                        .isInstanceOf(PaymentNotFoundException.class)
                        .hasMessage("Payment " + PaymentFixtures.PAYMENT_ID + " was not found."))
                .verify();
    }

    @Test
    void ownPaymentIncludesItsRefunds() {
        when(paymentRepository.findByIdAndUserId(PaymentFixtures.PAYMENT_ID, PaymentFixtures.USER_A))
                .thenReturn(Mono.just(PaymentFixtures.refundedPayment()));
        when(refundRepository.findByPaymentIdOrderByCreatedAtAsc(PaymentFixtures.PAYMENT_ID))
                .thenReturn(Flux.just(PaymentFixtures.refund(PaymentFixtures.PAYMENT_ID)));

        StepVerifier.create(service.findOwnById(PaymentFixtures.USER_A, PaymentFixtures.PAYMENT_ID))
                .assertNext(response -> {
                    assertThat(response.status()).isEqualTo(PaymentStatus.REFUNDED);
                    assertThat(response.refundedAmount()).isEqualByComparingTo(PaymentFixtures.AMOUNT);
                    assertThat(response.refunds()).singleElement()
                            .satisfies(refund -> assertThat(refund.id()).isEqualTo(PaymentFixtures.REFUND_ID));
                })
                .verifyComplete();
    }

    @Test
    void ownPaymentHidesItsUser() {
        when(paymentRepository.findByIdAndUserId(PaymentFixtures.PAYMENT_ID, PaymentFixtures.USER_A))
                .thenReturn(Mono.just(PaymentFixtures.succeededPayment()));
        when(refundRepository.findByPaymentIdOrderByCreatedAtAsc(PaymentFixtures.PAYMENT_ID))
                .thenReturn(Flux.empty());

        StepVerifier.create(service.findOwnById(PaymentFixtures.USER_A, PaymentFixtures.PAYMENT_ID))
                .assertNext(response -> assertThat(response.userId()).isNull())
                .verifyComplete();
    }

    @Test
    void anyPaymentIsFoundWithItsUser() {
        when(paymentRepository.findById(PaymentFixtures.PAYMENT_ID))
                .thenReturn(Mono.just(PaymentFixtures.refundedPayment()));
        when(refundRepository.findByPaymentIdOrderByCreatedAtAsc(PaymentFixtures.PAYMENT_ID))
                .thenReturn(Flux.just(PaymentFixtures.refund(PaymentFixtures.PAYMENT_ID)));

        StepVerifier.create(service.findById(PaymentFixtures.PAYMENT_ID))
                .assertNext(response -> {
                    assertThat(response.userId()).isEqualTo(PaymentFixtures.USER_A);
                    assertThat(response.refunds()).hasSize(1);
                })
                .verifyComplete();
        verify(paymentRepository, never()).findByIdAndUserId(anyString(), anyString());
    }

    @Test
    void unknownPaymentIsNotFound() {
        when(paymentRepository.findById(PaymentFixtures.PAYMENT_ID)).thenReturn(Mono.empty());

        StepVerifier.create(service.findById(PaymentFixtures.PAYMENT_ID))
                .expectError(PaymentNotFoundException.class)
                .verify();
    }

    @Test
    void ordersOfOtherUsersGiveAnEmptyPage() {
        when(paymentRepository.findByOrderIdAndUserIdOrderByCreatedAtDesc(PaymentFixtures.ORDER_ID,
                PaymentFixtures.USER_B)).thenReturn(Flux.empty());

        StepVerifier.create(service.findOwnByOrder(PaymentFixtures.USER_B, PaymentFixtures.ORDER_ID,
                        new PageQuery(0, 20)))
                .assertNext(page -> {
                    assertThat(page.content()).isEmpty();
                    assertThat(page.totalElements()).isZero();
                    assertThat(page.last()).isTrue();
                })
                .verifyComplete();
    }

    @Test
    void ownPaymentsOfAnOrderArePagedWithoutTheirUser() {
        when(paymentRepository.findByOrderIdAndUserIdOrderByCreatedAtDesc(PaymentFixtures.ORDER_ID,
                PaymentFixtures.USER_A)).thenReturn(Flux.just(PaymentFixtures.failedPayment(),
                PaymentFixtures.succeededPayment()));
        when(refundRepository.findByPaymentIdIn(List.of(PaymentFixtures.PAYMENT_ID))).thenReturn(Flux.empty());

        StepVerifier.create(service.findOwnByOrder(PaymentFixtures.USER_A, PaymentFixtures.ORDER_ID,
                        new PageQuery(1, 1)))
                .assertNext(page -> {
                    assertThat(page.totalElements()).isEqualTo(2);
                    assertThat(page.totalPages()).isEqualTo(2);
                    assertThat(page.last()).isTrue();
                    assertThat(page.content()).singleElement().satisfies(payment -> {
                        assertThat(payment.status()).isEqualTo(PaymentStatus.SUCCEEDED);
                        assertThat(payment.userId()).isNull();
                    });
                })
                .verifyComplete();
        verifyNoInteractions(queryRepository);
    }

    @Test
    void ownPageBeyondTheEndIsEmpty() {
        when(paymentRepository.findByOrderIdAndUserIdOrderByCreatedAtDesc(PaymentFixtures.ORDER_ID,
                PaymentFixtures.USER_A)).thenReturn(Flux.just(PaymentFixtures.succeededPayment()));

        StepVerifier.create(service.findOwnByOrder(PaymentFixtures.USER_A, PaymentFixtures.ORDER_ID,
                        new PageQuery(3, 20)))
                .assertNext(page -> {
                    assertThat(page.content()).isEmpty();
                    assertThat(page.totalElements()).isEqualTo(1);
                })
                .verifyComplete();
    }

    @Test
    void searchBuildsCriteriaSortAndPage() {
        PaymentSearchRequest request = new PaymentSearchRequest(PaymentStatus.SUCCEEDED, null,
                PaymentFixtures.USER_A, null, null, 1, 2, "amount,asc");
        ArgumentCaptor<PaymentSearchCriteria> criteria = ArgumentCaptor.forClass(PaymentSearchCriteria.class);
        when(queryRepository.search(criteria.capture(), eq(new SortQuery("amount", false)),
                eq(new PageQuery(1, 2)))).thenReturn(Flux.just(PaymentFixtures.succeededPayment()));
        when(queryRepository.count(any())).thenReturn(Mono.just(3L));
        when(refundRepository.findByPaymentIdIn(List.of(PaymentFixtures.PAYMENT_ID))).thenReturn(Flux.empty());

        StepVerifier.create(service.search(request))
                .assertNext(page -> {
                    assertThat(page.totalElements()).isEqualTo(3);
                    assertThat(page.totalPages()).isEqualTo(2);
                    assertThat(page.page()).isEqualTo(1);
                    assertThat(page.last()).isTrue();
                    assertThat(page.content()).singleElement().satisfies(payment -> {
                        assertThat(payment.userId()).isEqualTo(PaymentFixtures.USER_A);
                        assertThat(payment.refunds()).isEmpty();
                    });
                })
                .verifyComplete();
        assertThat(criteria.getValue().status()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(criteria.getValue().userId()).isEqualTo(PaymentFixtures.USER_A);
    }
}
