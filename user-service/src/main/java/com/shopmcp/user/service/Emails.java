package com.shopmcp.user.service;

import java.util.Locale;

final class Emails {

    private static final char AT = '@';

    private Emails() {
    }

    static String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    static String localPart(String email) {
        int at = email.indexOf(AT);
        return at > 0 ? email.substring(0, at) : email;
    }
}
