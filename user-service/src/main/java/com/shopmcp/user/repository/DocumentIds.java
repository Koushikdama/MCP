package com.shopmcp.user.repository;

final class DocumentIds {

    private static final int MAX_LENGTH = 1500;
    private static final String RESERVED_MARKER = "__";
    private static final String CURRENT = ".";
    private static final String PARENT = "..";

    private DocumentIds() {
    }

    static boolean isValid(String id) {
        return id != null
                && !id.isBlank()
                && id.length() <= MAX_LENGTH
                && id.indexOf('/') < 0
                && !CURRENT.equals(id)
                && !PARENT.equals(id)
                && !(id.startsWith(RESERVED_MARKER) && id.endsWith(RESERVED_MARKER));
    }
}
