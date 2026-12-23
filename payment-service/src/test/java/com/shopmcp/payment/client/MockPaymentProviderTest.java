package com.shopmcp.payment.client;

import static org.assertj.core.api.Assertions.assertThat;

import com.shopmcp.payment.client.dto.ChargeCommand;
import com.shopmcp.payment.client.dto.ChargeResult;
import com.shopmcp.payment.client.dto.RefundCommand;
import com.shopmcp.payment.config.PaymentProperties;
import com.shopmcp.payment.entity.CardBrand;
import com.shopmcp.payment.entity.PaymentFailureCode;
import com.shopmcp.payment.entity.PaymentMethod;
import java.math.BigDecimal;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import reactor.test.StepVerifier;

class MockPaymentProviderTest {

    private static final Duration LATENCY = Duration.ofMillis(300);
    private static final Duration SLOW_LATENCY = Duration.ofSeconds(6);
    private static final BigDecimal AMOUNT = new BigDecimal("2647.00");
    private static final String KEY = "pay:key";
    private static final String CHARGE_REFERENCE = "^MOCK-[0-9A-HJKMNP-TV-Z]{6}$";
    private static final String REFUND_REFERENCE = "^MOCKRF-[0-9A-HJKMNP-TV-Z]{6}$";

    private final MockPaymentProvider provider = new MockPaymentProvider(
            new PaymentProperties("mock", new PaymentProperties.Mock(LATENCY, SLOW_LATENCY)),
            new ProviderReferenceGenerator());

    @ParameterizedTest
    @CsvSource({
        "tok_visa, true, VISA, 4242, ",
        "tok_mastercard, true, MASTERCARD, 4444, ",
        "tok_rupay_test, true, UNKNOWN, 0000, ",
        "tok_fail, false, , , CARD_DECLINED",
        "tok_insufficient, false, , , INSUFFICIENT_FUNDS"
    })
    void cardTokensFollowTheTestTokenTable(String token, boolean approved, CardBrand brand, String last4,
                                           PaymentFailureCode failureCode) {
        StepVerifier.withVirtualTime(() -> provider.charge(card(token)))
                .expectSubscription()
                .expectNoEvent(LATENCY.minusMillis(1))
                .thenAwait(Duration.ofMillis(1))
                .assertNext(result -> {
                    assertThat(result.approved()).isEqualTo(approved);
                    assertThat(result.cardBrand()).isEqualTo(brand);
                    assertThat(result.cardLast4()).isEqualTo(last4);
                    assertThat(result.failureCode()).isEqualTo(failureCode);
                    assertThat(result.providerReference()).matches(CHARGE_REFERENCE);
                    assertThat(result.failureReason())
                            .isEqualTo(failureCode == null ? null : failureCode.defaultReason());
                })
                .verifyComplete();
    }

    @Test
    void slowTokenWaitsTheSlowLatencyWithoutBlocking() {
        StepVerifier.withVirtualTime(() -> provider.charge(card("tok_slow")))
                .expectSubscription()
                .expectNoEvent(Duration.ofSeconds(5))
                .thenAwait(Duration.ofSeconds(1))
                .assertNext(result -> {
                    assertThat(result.approved()).isTrue();
                    assertThat(result.cardBrand()).isEqualTo(CardBrand.VISA);
                    assertThat(result.cardLast4()).isEqualTo("4242");
                })
                .verifyComplete();
    }

    @Test
    void upiFailIdIsDeclined() {
        StepVerifier.withVirtualTime(() -> provider.charge(upi("fail@upi")))
                .thenAwait(LATENCY)
                .assertNext(result -> {
                    assertThat(result.approved()).isFalse();
                    assertThat(result.failureCode()).isEqualTo(PaymentFailureCode.UPI_DECLINED);
                    assertThat(result.failureReason())
                            .isEqualTo("The UPI payment was declined by the payer's bank.");
                })
                .verifyComplete();
    }

    @Test
    void otherUpiIdsSucceedWithoutCardDetails() {
        StepVerifier.withVirtualTime(() -> provider.charge(upi("asha.rao@okicici")))
                .thenAwait(LATENCY)
                .assertNext(result -> {
                    assertThat(result.approved()).isTrue();
                    assertThat(result.cardBrand()).isNull();
                    assertThat(result.cardLast4()).isNull();
                })
                .verifyComplete();
    }

    @Test
    void refundAlwaysSucceedsWithRefundReference() {
        StepVerifier.withVirtualTime(() -> provider.refund(new RefundCommand("refund:key", "MOCK-8F3K2L", AMOUNT,
                        "reason")))
                .expectSubscription()
                .expectNoEvent(LATENCY.minusMillis(1))
                .thenAwait(Duration.ofMillis(1))
                .assertNext(result -> assertThat(result.providerReference()).matches(REFUND_REFERENCE))
                .verifyComplete();
    }

    @Test
    void commandToStringNeverContainsInstrumentDetails() {
        ChargeCommand command = new ChargeCommand(KEY, AMOUNT, "INR", PaymentMethod.UPI, "tok_visa",
                "asha.rao@okicici");
        assertThat(command.toString()).doesNotContain("tok_visa", "asha.rao", KEY);
    }

    @Test
    void approvedResultHasNoFailure() {
        ChargeResult result = ChargeResult.approved("MOCK-AAAAAA", CardBrand.VISA, "4242");
        assertThat(result.failureCode()).isNull();
        assertThat(result.failureReason()).isNull();
    }

    private static ChargeCommand card(String token) {
        return new ChargeCommand(KEY, AMOUNT, "INR", PaymentMethod.CARD, token, null);
    }

    private static ChargeCommand upi(String upiId) {
        return new ChargeCommand(KEY, AMOUNT, "INR", PaymentMethod.UPI, null, upiId);
    }
}
