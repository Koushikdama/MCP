package com.shopmcp.notification.client.email;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class EmailMaskerTest {

    @ParameterizedTest
    @CsvSource({
            "asha@example.com, as***@example.com",
            "ab@example.com, a***@example.com",
            "a@example.com, a***@example.com",
            "rahul.k@shop.dev, ra***@shop.dev"
    })
    void masksLocalPart(String email, String expected) {
        assertThat(EmailMasker.mask(email)).isEqualTo(expected);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "no-at-sign", "@example.com", "asha@", "a@b@c"})
    void invalidInputIsFullyMasked(String email) {
        assertThat(EmailMasker.mask(email)).isEqualTo(EmailMasker.MASK);
    }
}
