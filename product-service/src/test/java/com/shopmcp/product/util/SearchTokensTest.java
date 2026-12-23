package com.shopmcp.product.util;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SearchTokensTest {

    @Test
    void producesLowercasePrefixesOfEveryWord() {
        assertThat(SearchTokens.tokenize("Boat Airdopes", "boAt"))
                .contains("bo", "boa", "boat", "ai", "airdopes")
                .doesNotContain("Boat", "b")
                .doesNotHaveDuplicates();
    }

    @Test
    void stripsAccents() {
        assertThat(SearchTokens.tokenize("Café")).contains("cafe");
    }

    @Test
    void queryTokenIsLongestWord() {
        assertThat(SearchTokens.queryToken("  wireless EARBUDS x ")).contains("wireless");
        assertThat(SearchTokens.queryToken("a")).isEmpty();
        assertThat(SearchTokens.queryToken(null)).isEmpty();
    }
}
