package com.shopmcp.payment.service;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.shopmcp.payment.PaymentFixtures;
import com.shopmcp.payment.exception.InvalidPaymentDetailsException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class PaymentDetailsValidatorTest {

    private final PaymentDetailsValidator validator = new PaymentDetailsValidator();

    @ParameterizedTest
    @ValueSource(strings = {"tok_visa", "tok_slow", "tok_rupay_test"})
    void acceptsWellFormedCardTokens(String token) {
        assertThatCode(() -> validator.validate(PaymentFixtures.cardRequest(token))).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"4111111111111111", "tok-visa", "tok_"})
    void rejectsMalformedCardTokens(String token) {
        assertThatThrownBy(() -> validator.validate(PaymentFixtures.cardRequest(token)))
                .isInstanceOf(InvalidPaymentDetailsException.class)
                .hasMessage("A valid cardToken is required for CARD payments.")
                .extracting("code").isEqualTo(InvalidPaymentDetailsException.CODE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"asha.rao@okicici", "9876543210@ybl", "fail@upi"})
    void acceptsWellFormedUpiIds(String upiId) {
        assertThatCode(() -> validator.validate(PaymentFixtures.upiRequest(upiId))).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"asha@", "a@okicici", "asha.rao@ok1cici"})
    void rejectsMalformedUpiIds(String upiId) {
        assertThatThrownBy(() -> validator.validate(PaymentFixtures.upiRequest(upiId)))
                .isInstanceOf(InvalidPaymentDetailsException.class)
                .hasMessage("A valid upiId is required for UPI payments.");
    }
}
