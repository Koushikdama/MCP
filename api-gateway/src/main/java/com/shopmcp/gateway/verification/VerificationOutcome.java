package com.shopmcp.gateway.verification;

public sealed interface VerificationOutcome {

    record Verified(String email) implements VerificationOutcome {
    }

    record Expired(String email) implements VerificationOutcome {
    }

    record Invalid() implements VerificationOutcome {
    }
}
