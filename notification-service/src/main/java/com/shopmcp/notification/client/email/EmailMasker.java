package com.shopmcp.notification.client.email;

public final class EmailMasker {

    public static final String MASK = "***";
    private static final char AT = '@';
    private static final int SHORT_LOCAL_PART = 2;
    private static final int KEPT_CHARS = 2;
    private static final int KEPT_CHARS_SHORT = 1;

    private EmailMasker() {
    }

    public static String mask(String email) {
        if (email == null) {
            return MASK;
        }
        int at = email.indexOf(AT);
        if (at <= 0 || at != email.lastIndexOf(AT) || at == email.length() - 1) {
            return MASK;
        }
        String local = email.substring(0, at);
        int kept = local.length() <= SHORT_LOCAL_PART ? KEPT_CHARS_SHORT : KEPT_CHARS;
        return local.substring(0, kept) + MASK + email.substring(at);
    }
}
