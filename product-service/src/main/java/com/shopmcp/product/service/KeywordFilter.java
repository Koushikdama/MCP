package com.shopmcp.product.service;

import com.shopmcp.product.util.SearchTokens;
import java.util.Optional;

record KeywordFilter(String token, boolean matchesNothing) {

    private static final KeywordFilter NONE = new KeywordFilter(null, false);
    private static final KeywordFilter NOTHING = new KeywordFilter(null, true);

    static KeywordFilter of(String query) {
        if (query == null || query.isBlank()) {
            return NONE;
        }
        Optional<String> token = SearchTokens.queryToken(query);
        return token.map(value -> new KeywordFilter(value, false)).orElse(NOTHING);
    }
}
