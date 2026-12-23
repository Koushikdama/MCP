package com.shopmcp.payment.client;

import java.security.SecureRandom;
import org.springframework.stereotype.Component;

@Component
public class ProviderReferenceGenerator {

    static final String CHARGE_PREFIX = "MOCK-";
    static final String REFUND_PREFIX = "MOCKRF-";
    static final String ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";
    static final int SUFFIX_LENGTH = 6;

    private final SecureRandom random = new SecureRandom();

    public String chargeReference() {
        return CHARGE_PREFIX + suffix();
    }

    public String refundReference() {
        return REFUND_PREFIX + suffix();
    }

    private String suffix() {
        StringBuilder builder = new StringBuilder(SUFFIX_LENGTH);
        for (int index = 0; index < SUFFIX_LENGTH; index++) {
            builder.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        }
        return builder.toString();
    }
}
