package com.shopmcp.gateway.google;

import com.shopmcp.gateway.config.GoogleProperties;
import com.shopmcp.gateway.exception.ErrorCode;
import com.shopmcp.gateway.exception.ShopException;
import java.util.List;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusReactiveJwtDecoder;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

@Component
public class GoogleIdTokenVerifier {

    private static final String NONCE = "nonce";
    private static final String EMAIL = "email";
    private static final String EMAIL_VERIFIED = "email_verified";
    private static final String GIVEN_NAME = "given_name";
    private static final String FAMILY_NAME = "family_name";

    private final NimbusReactiveJwtDecoder decoder;

    public GoogleIdTokenVerifier(GoogleProperties properties) {
        this.decoder = NimbusReactiveJwtDecoder.withJwkSetUri(properties.jwkSetUri()).build();
        this.decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                new JwtTimestampValidator(),
                new JwtClaimValidator<Object>(JwtClaimNames.ISS,
                        issuer -> issuer != null && properties.issuers().contains(issuer.toString())),
                new JwtClaimValidator<List<String>>(JwtClaimNames.AUD,
                        audience -> audience != null && audience.contains(properties.clientId()))));
    }

    public Mono<GoogleIdentity> verify(String idToken, String expectedNonce) {
        return decoder.decode(idToken)
                .onErrorMap(JwtException.class, error -> invalid())
                .filter(jwt -> expectedNonce.equals(jwt.getClaimAsString(NONCE)))
                .switchIfEmpty(Mono.error(GoogleIdTokenVerifier::invalid))
                .flatMap(GoogleIdTokenVerifier::identity);
    }

    private static Mono<GoogleIdentity> identity(Jwt jwt) {
        String email = jwt.getClaimAsString(EMAIL);
        if (email == null || email.isBlank()) {
            return Mono.error(new ShopException(ErrorCode.GOOGLE_SIGN_IN_FAILED,
                    "Google did not share an email address for this account."));
        }
        return Mono.just(new GoogleIdentity(jwt.getSubject(), email,
                Boolean.TRUE.equals(jwt.getClaimAsBoolean(EMAIL_VERIFIED)),
                jwt.getClaimAsString(GIVEN_NAME), jwt.getClaimAsString(FAMILY_NAME)));
    }

    private static ShopException invalid() {
        return new ShopException(ErrorCode.GOOGLE_SIGN_IN_FAILED, "Google returned an invalid identity token.");
    }
}
