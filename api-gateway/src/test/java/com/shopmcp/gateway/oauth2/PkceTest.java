package com.shopmcp.gateway.oauth2;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PkceTest {

    private static final String RFC_VERIFIER = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk";
    private static final String RFC_CHALLENGE = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM";

    @Test
    void matchesTheRfc7636Example() {
        assertThat(Pkce.challengeOf(RFC_VERIFIER)).isEqualTo(RFC_CHALLENGE);
        assertThat(Pkce.matches(RFC_VERIFIER, RFC_CHALLENGE)).isTrue();
    }

    @Test
    void rejectsAWrongVerifier() {
        assertThat(Pkce.matches(RFC_VERIFIER.replace('d', 'e'), RFC_CHALLENGE)).isFalse();
    }

    @Test
    void enforcesVerifierAndChallengeSyntax() {
        assertThat(Pkce.isValidVerifier("short")).isFalse();
        assertThat(Pkce.isValidVerifier("a".repeat(129))).isFalse();
        assertThat(Pkce.isValidVerifier("a".repeat(42) + "!")).isFalse();
        assertThat(Pkce.isValidVerifier("a".repeat(43))).isTrue();
        assertThat(Pkce.isValidChallenge(RFC_CHALLENGE + "=")).isFalse();
        assertThat(Pkce.matches(RFC_CHALLENGE, RFC_CHALLENGE)).isFalse();
    }
}
