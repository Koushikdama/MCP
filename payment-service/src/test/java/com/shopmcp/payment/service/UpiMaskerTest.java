package com.shopmcp.payment.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class UpiMaskerTest {

    private final UpiMasker masker = new UpiMasker();

    @ParameterizedTest
    @CsvSource({
        "asha.rao@okicici, as****@okicici",
        "9876543210@ybl, 98****@ybl",
        "fail@upi, fa****@upi"
    })
    void keepsTwoCharactersAndTheProvider(String upiId, String expected) {
        assertThat(masker.mask(upiId)).isEqualTo(expected);
    }
}
