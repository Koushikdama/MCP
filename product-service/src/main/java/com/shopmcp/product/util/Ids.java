package com.shopmcp.product.util;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

public final class Ids {

    private static final String SEPARATOR = ":";

    private Ids() {
    }

    public static String newId() {
        return UUID.randomUUID().toString();
    }

    public static String derived(String... parts) {
        return UUID.nameUUIDFromBytes(String.join(SEPARATOR, parts).getBytes(StandardCharsets.UTF_8)).toString();
    }
}
