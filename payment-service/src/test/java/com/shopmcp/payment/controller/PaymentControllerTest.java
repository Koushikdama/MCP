package com.shopmcp.payment.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.shopmcp.payment.GatewayUsers;
import com.shopmcp.payment.PaymentFixtures;
import com.shopmcp.payment.dto.request.PaymentSearchRequest;
import com.shopmcp.payment.dto.response.PageResponse;
import com.shopmcp.payment.entity.PaymentStatus;
import com.shopmcp.payment.exception.PaymentNotFoundException;
import com.shopmcp.payment.mapper.PaymentMapper;
import com.shopmcp.payment.security.GatewayHeaders;
import com.shopmcp.payment.service.PaymentQueryService;
import com.shopmcp.payment.web.PageQuery;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webflux.test.autoconfigure.WebFluxTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;

@WebFluxTest(controllers = PaymentController.class)
@Import(ControllerTestConfig.class)
class PaymentControllerTest {

    private static final String PAYMENT_URI = "/api/payments/{paymentId}";
    private static final String LIST_URI = "/api/payments";
    private static final String OWN_LIST_URI = "/api/payments?orderId={orderId}";
    private static final String READ_ANY = "payments:read";
    private static final String READ_OWN = "payments:read:own";
    private final PaymentMapper mapper = new PaymentMapper();

    @Autowired
    private WebTestClient webTestClient;

    @MockitoBean
    private PaymentQueryService queryService;

    @Test
    void ownerGetsThePaymentWithoutSensitiveFields() {
        when(queryService.findOwnById(PaymentFixtures.USER_A, PaymentFixtures.PAYMENT_ID))
                .thenReturn(Mono.just(mapper.toOwnResponse(PaymentFixtures.succeededPayment(), List.of())));

        asUser(PaymentFixtures.USER_A, READ_OWN)
                .get().uri(PAYMENT_URI, PaymentFixtures.PAYMENT_ID)
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.id").isEqualTo(PaymentFixtures.PAYMENT_ID)
                .jsonPath("$.amount").isEqualTo(2647.0)
                .jsonPath("$.currency").isEqualTo("INR")
                .jsonPath("$.status").isEqualTo("SUCCEEDED")
                .jsonPath("$.cardBrand").isEqualTo("VISA")
                .jsonPath("$.cardLast4").isEqualTo("4242")
                .jsonPath("$.refundedAmount").isEqualTo(0.0)
                .jsonPath("$.refunds").isEmpty()
                .jsonPath("$.createdAt").isEqualTo("2026-10-14T10:16:02Z")
                .jsonPath("$.userId").doesNotExist()
                .jsonPath("$.idempotencyKey").doesNotExist()
                .jsonPath("$.failureCode").doesNotExist()
                .jsonPath("$.upiIdMasked").doesNotExist();
        verify(queryService, never()).findById(anyString());
    }

    @Test
    void anotherUsersPaymentIsNotFound() {
        when(queryService.findOwnById(PaymentFixtures.USER_B, PaymentFixtures.PAYMENT_ID))
                .thenReturn(Mono.error(new PaymentNotFoundException(PaymentFixtures.PAYMENT_ID)));

        asUser(PaymentFixtures.USER_B, READ_OWN)
                .get().uri(PAYMENT_URI, PaymentFixtures.PAYMENT_ID)
                .exchange()
                .expectStatus().isNotFound()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody()
                .jsonPath("$.code").isEqualTo("PAYMENT_NOT_FOUND")
                .jsonPath("$.title").isEqualTo("Payment not found")
                .jsonPath("$.type").isEqualTo("https://shopmcp.dev/errors/payment-not-found")
                .jsonPath("$.detail").isEqualTo("Payment " + PaymentFixtures.PAYMENT_ID + " was not found.");
    }

    @Test
    void callerWithPaymentsReadGetsAnyPaymentWithItsUser() {
        when(queryService.findById(PaymentFixtures.PAYMENT_ID))
                .thenReturn(Mono.just(mapper.toResponse(PaymentFixtures.succeededPayment(), List.of())));

        asUser(PaymentFixtures.USER_B, READ_ANY)
                .get().uri(PAYMENT_URI, PaymentFixtures.PAYMENT_ID)
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.id").isEqualTo(PaymentFixtures.PAYMENT_ID)
                .jsonPath("$.userId").isEqualTo(PaymentFixtures.USER_A)
                .jsonPath("$.idempotencyKey").doesNotExist();
        verify(queryService, never()).findOwnById(anyString(), anyString());
    }

    @Test
    void paymentIdMustBeAUuid() {
        asUser(PaymentFixtures.USER_A, READ_OWN)
                .get().uri(PAYMENT_URI, "not-a-uuid")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath("$.code").isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void missingUserIdIsUnauthorized() {
        webTestClient.get().uri(PAYMENT_URI, PaymentFixtures.PAYMENT_ID)
                .exchange()
                .expectStatus().isUnauthorized()
                .expectBody()
                .jsonPath("$.code").isEqualTo("UNAUTHORIZED");
        verifyNoInteractions(queryService);
    }

    @Test
    void permissionsWithoutAUserIdAreUnauthorized() {
        webTestClient.get().uri(LIST_URI)
                .header(GatewayHeaders.USER_ROLES, "USER")
                .header(GatewayHeaders.USER_PERMISSIONS, READ_ANY)
                .exchange()
                .expectStatus().isUnauthorized()
                .expectBody()
                .jsonPath("$.code").isEqualTo("UNAUTHORIZED");
        verifyNoInteractions(queryService);
    }

    @Test
    void blankUserIdIsUnauthorizedEvenWithABearerToken() {
        webTestClient.get().uri(PAYMENT_URI, PaymentFixtures.PAYMENT_ID)
                .header(HttpHeaders.AUTHORIZATION, "Bearer not-a-real-token")
                .header(GatewayHeaders.USER_ID, " ")
                .header(GatewayHeaders.USER_PERMISSIONS, READ_ANY)
                .exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody()
                .jsonPath("$.code").isEqualTo("UNAUTHORIZED");
        verifyNoInteractions(queryService);
    }

    @Test
    void ownListByOrderReturnsAPage() {
        when(queryService.findOwnByOrder(PaymentFixtures.USER_A, PaymentFixtures.ORDER_ID, new PageQuery(0, 20)))
                .thenReturn(Mono.just(PageResponse.of(
                        List.of(mapper.toOwnResponse(PaymentFixtures.failedPayment(), List.of())), 0, 20, 1)));

        asUser(PaymentFixtures.USER_A, READ_OWN)
                .get().uri(OWN_LIST_URI, PaymentFixtures.ORDER_ID)
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.content.length()").isEqualTo(1)
                .jsonPath("$.content[0].status").isEqualTo("FAILED")
                .jsonPath("$.content[0].failureCode").isEqualTo("CARD_DECLINED")
                .jsonPath("$.content[0].failureReason").isEqualTo("The card was declined by the issuing bank.")
                .jsonPath("$.content[0].userId").doesNotExist()
                .jsonPath("$.totalElements").isEqualTo(1)
                .jsonPath("$.first").isEqualTo(true)
                .jsonPath("$.last").isEqualTo(true);
        verify(queryService, never()).search(any());
    }

    @Test
    void ownListIgnoresTheUserFilterAndKeepsPaging() {
        when(queryService.findOwnByOrder(PaymentFixtures.USER_B, PaymentFixtures.ORDER_ID, new PageQuery(1, 5)))
                .thenReturn(Mono.just(PageResponse.of(List.of(), 1, 5, 0)));

        asUser(PaymentFixtures.USER_B, READ_OWN)
                .get().uri(OWN_LIST_URI + "&userId={userId}&page=1&size=5", PaymentFixtures.ORDER_ID,
                        PaymentFixtures.USER_A)
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.content").isEmpty()
                .jsonPath("$.page").isEqualTo(1)
                .jsonPath("$.size").isEqualTo(5)
                .jsonPath("$.totalElements").isEqualTo(0);
        verify(queryService, never()).search(any());
    }

    @Test
    void ownListRequiresTheOrderId() {
        asUser(PaymentFixtures.USER_A, READ_OWN)
                .get().uri(LIST_URI)
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath("$.code").isEqualTo("VALIDATION_FAILED")
                .jsonPath("$.errors[0].field").isEqualTo("orderId");
        verifyNoInteractions(queryService);
    }

    @Test
    void listRejectsAMalformedOrderId() {
        asUser(PaymentFixtures.USER_A, READ_OWN)
                .get().uri(OWN_LIST_URI, "ORD-20261014-7KQ2M9")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath("$.code").isEqualTo("VALIDATION_FAILED")
                .jsonPath("$.errors[0].field").isEqualTo("orderId");
        verifyNoInteractions(queryService);
    }

    @Test
    void callerWithPaymentsReadSearchesTheLedger() {
        ArgumentCaptor<PaymentSearchRequest> request = ArgumentCaptor.forClass(PaymentSearchRequest.class);
        when(queryService.search(request.capture())).thenReturn(Mono.just(PageResponse.of(
                List.of(mapper.toResponse(PaymentFixtures.succeededPayment(), List.of())), 0, 20, 1)));

        asUser(PaymentFixtures.USER_B, READ_ANY)
                .get().uri(LIST_URI + "?status=SUCCEEDED&from=2026-10-12T00:00:00Z&to=2026-10-15T00:00:00Z")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.content[0].userId").isEqualTo(PaymentFixtures.USER_A)
                .jsonPath("$.content[0].idempotencyKey").doesNotExist()
                .jsonPath("$.totalElements").isEqualTo(1)
                .jsonPath("$.first").isEqualTo(true)
                .jsonPath("$.last").isEqualTo(true);
        assertThat(request.getValue().status()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(request.getValue().from()).isEqualTo(Instant.parse("2026-10-12T00:00:00Z"));
        assertThat(request.getValue().orderId()).isNull();
        verify(queryService, never()).findOwnByOrder(anyString(), anyString(), any());
    }

    @Test
    void userWithoutPermissionsKeepsTheOwnList() {
        when(queryService.findOwnByOrder(PaymentFixtures.USER_B, PaymentFixtures.ORDER_ID, new PageQuery(0, 20)))
                .thenReturn(Mono.just(PageResponse.of(List.of(), 0, 20, 0)));

        webTestClient.get().uri(OWN_LIST_URI, PaymentFixtures.ORDER_ID)
                .headers(GatewayUsers.headers(PaymentFixtures.USER_B, List.of(), List.of()))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.totalElements").isEqualTo(0);
        verify(queryService, never()).search(any());
    }

    @Test
    void disallowedSortFieldIsAValidationFailure() {
        assertValidationFailure("?sort=userId,asc", "sort");
    }

    @Test
    void pageSizeAboveTheMaximumIsAValidationFailure() {
        assertValidationFailure("?size=101", "size");
    }

    @Test
    void negativePageIsAValidationFailure() {
        assertValidationFailure("?page=-1", "page");
    }

    @Test
    void malformedUserIdIsAValidationFailure() {
        assertValidationFailure("?userId=asha", "userId");
    }

    @Test
    void fromMustBeBeforeTo() {
        assertValidationFailure("?from=2026-10-15T00:00:00Z&to=2026-10-14T00:00:00Z", "rangeValid");
    }

    @Test
    void unknownStatusIsAValidationFailure() {
        assertValidationFailure("?status=PENDING", "status");
    }

    private void assertValidationFailure(String query, String field) {
        asUser(PaymentFixtures.USER_B, READ_ANY)
                .get().uri(LIST_URI + query)
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath("$.code").isEqualTo("VALIDATION_FAILED")
                .jsonPath("$.errors[0].field").isEqualTo(field);
        verifyNoInteractions(queryService);
    }

    private WebTestClient asUser(String userId, String permissions) {
        return webTestClient.mutate()
                .defaultHeaders(GatewayUsers.user(userId, permissions))
                .build();
    }
}
