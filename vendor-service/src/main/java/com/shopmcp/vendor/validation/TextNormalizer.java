package com.shopmcp.vendor.validation;

import java.util.Locale;
import java.util.regex.Pattern;

public final class TextNormalizer {

    private static final Pattern WHITESPACE = Pattern.compile("\\s+");
    private static final String SINGLE_SPACE = " ";

    private TextNormalizer() {
    }

    public static String trim(String value) {
        return value == null ? null : value.trim();
    }

    public static String collapseWhitespace(String value) {
        return value == null ? null : WHITESPACE.matcher(value.trim()).replaceAll(SINGLE_SPACE);
    }

    public static String lowerCase(String value) {
        return value == null ? null : value.trim().toLowerCase(Locale.ROOT);
    }

    public static String upperCase(String value) {
        return value == null ? null : value.trim().toUpperCase(Locale.ROOT);
    }
}
