package com.shopmcp.vendor.service;

import com.shopmcp.vendor.util.SearchTokens;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

@Component
public class SlugGenerator {

    private static final Pattern SEPARATORS = Pattern.compile("[^\\p{L}\\p{N}]+");
    private static final Pattern EDGE_DASHES = Pattern.compile("(^-+)|(-+$)");
    private static final String DASH = "-";
    private static final String EMPTY = "";

    public String slugify(String storeName) {
        String dashed = SEPARATORS.matcher(SearchTokens.normalize(storeName)).replaceAll(DASH);
        return EDGE_DASHES.matcher(dashed).replaceAll(EMPTY);
    }
}
