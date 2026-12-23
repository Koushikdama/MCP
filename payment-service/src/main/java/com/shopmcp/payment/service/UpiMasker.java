package com.shopmcp.payment.service;

import org.springframework.stereotype.Component;

@Component
public class UpiMasker {

    private static final char HANDLE_SEPARATOR = '@';
    private static final int VISIBLE_PREFIX_LENGTH = 2;
    private static final String MASK = "****";

    public String mask(String upiId) {
        int separator = upiId.lastIndexOf(HANDLE_SEPARATOR);
        return upiId.substring(0, VISIBLE_PREFIX_LENGTH) + MASK + upiId.substring(separator);
    }
}
