package com.shopmcp.gateway.oauth2;

import org.springframework.http.HttpStatus;

public class OAuth2Exception extends RuntimeException {

    private final String error;
    private final HttpStatus status;

    public OAuth2Exception(String error, String description, HttpStatus status) {
        super(description);
        this.error = error;
        this.status = status;
    }

    public static OAuth2Exception invalidGrant(String description) {
        return new OAuth2Exception(OAuth2Error.INVALID_GRANT, description, HttpStatus.BAD_REQUEST);
    }

    public static OAuth2Exception invalidRequest(String description) {
        return new OAuth2Exception(OAuth2Error.INVALID_REQUEST, description, HttpStatus.BAD_REQUEST);
    }

    public String error() {
        return error;
    }

    public HttpStatus status() {
        return status;
    }
}
