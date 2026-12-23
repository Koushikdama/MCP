package com.shopmcp.gateway.oauth2;

public sealed interface AuthorizationOutcome {

    record Accepted(AuthorizationRequest request) implements AuthorizationOutcome {
    }

    record Redirect(String location) implements AuthorizationOutcome {
    }

    record Rejected(String message) implements AuthorizationOutcome {
    }
}
