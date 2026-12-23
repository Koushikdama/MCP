package com.shopmcp.gateway.client.dto;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public record IdentityErrorResponse(Body error) {

    private static final Pattern CODE = Pattern.compile("^[A-Z_]+");

    public Optional<String> code() {
        if (error == null || error.message() == null) {
            return Optional.empty();
        }
        Matcher matcher = CODE.matcher(error.message().trim());
        return matcher.find() ? Optional.of(matcher.group()) : Optional.empty();
    }

    public record Body(int code, String message) {
    }
}
