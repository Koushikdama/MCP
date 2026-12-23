package com.shopmcp.product.util;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

public final class SearchTokens {

    public static final int MIN_PREFIX_LENGTH = 2;
    public static final int MAX_PREFIX_LENGTH = 15;
    private static final Pattern NON_ALPHANUMERIC = Pattern.compile("[^\\p{L}\\p{N}]+");
    private static final Pattern DIACRITICS = Pattern.compile("\\p{M}+");

    private SearchTokens() {
    }

    public static List<String> tokenize(String... texts) {
        Set<String> tokens = new LinkedHashSet<>();
        Arrays.stream(texts)
                .filter(Objects::nonNull)
                .flatMap(text -> words(text).stream())
                .forEach(word -> addPrefixes(word, tokens));
        return List.copyOf(tokens);
    }

    public static Optional<String> queryToken(String query) {
        if (query == null) {
            return Optional.empty();
        }
        return words(query).stream()
                .max(Comparator.comparingInt(String::length))
                .filter(word -> word.length() >= MIN_PREFIX_LENGTH)
                .map(word -> word.length() > MAX_PREFIX_LENGTH ? word.substring(0, MAX_PREFIX_LENGTH) : word);
    }

    public static String normalize(String text) {
        String decomposed = Normalizer.normalize(text, Normalizer.Form.NFD);
        return DIACRITICS.matcher(decomposed).replaceAll("").toLowerCase(Locale.ROOT).trim();
    }

    private static List<String> words(String text) {
        return Arrays.stream(NON_ALPHANUMERIC.split(normalize(text)))
                .filter(word -> !word.isBlank())
                .toList();
    }

    private static void addPrefixes(String word, Set<String> tokens) {
        int limit = Math.min(word.length(), MAX_PREFIX_LENGTH);
        for (int length = MIN_PREFIX_LENGTH; length <= limit; length++) {
            tokens.add(word.substring(0, length));
        }
        if (word.length() < MIN_PREFIX_LENGTH) {
            tokens.add(word);
        }
    }
}
