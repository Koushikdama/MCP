package com.shopmcp.gateway.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import reactor.test.StepVerifier;

class JwtRoleConverterTest {

    private final JwtRoleConverter converter = new JwtRoleConverter();

    @Test
    void mapsRolesOnly() {
        Jwt jwt = Jwt.withTokenValue("token").header("alg", "RS256").subject("user-1")
                .claim(ShopClaims.ROLES, List.of("USER", "SUPPORT_AGENT"))
                .claim(ShopClaims.PERMISSIONS, List.of("orders:read"))
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build();

        StepVerifier.create(converter.convert(jwt))
                .assertNext(token -> assertThat(token.getAuthorities())
                        .extracting(GrantedAuthority::getAuthority)
                        .containsExactlyInAnyOrder("ROLE_USER", "ROLE_SUPPORT_AGENT"))
                .verifyComplete();
    }

    @Test
    void missingClaimsMeanNoAuthorities() {
        Jwt jwt = Jwt.withTokenValue("token").header("alg", "RS256").subject("user-2")
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build();

        StepVerifier.create(converter.convert(jwt))
                .assertNext(token -> assertThat(token.getAuthorities()).isEmpty())
                .verifyComplete();
    }
}
