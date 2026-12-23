package com.shopmcp.gateway.support;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.time.Instant;
import java.util.Date;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

public final class GoogleStub {

    public static final String CLIENT_ID = "test-google-client.apps.googleusercontent.com";
    public static final String AUTHORIZATION_URI = "https://accounts.google.test/o/oauth2/v2/auth";
    public static final String REDIRECT_URI = "http://localhost:8080/oauth2/google/callback";
    public static final String TOKEN_PATH = "/google/token";
    public static final String CERTS_PATH = "/google/certs";
    public static final String SUBJECT = "109876543210987654321";
    private static final String ISSUER = "https://accounts.google.com";
    private static final RSAKey KEY = generate();

    private GoogleStub() {
    }

    public static void issuesIdToken(WireMockServer server, String nonce, String audience, boolean emailVerified) {
        server.stubFor(get(urlEqualTo(CERTS_PATH)).willReturn(aResponse()
                .withHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .withBody(new JWKSet(KEY.toPublicJWK()).toString())));
        server.stubFor(post(urlEqualTo(TOKEN_PATH)).willReturn(aResponse()
                .withHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .withBody("{\"access_token\":\"google-access\",\"token_type\":\"Bearer\",\"expires_in\":3599,"
                        + "\"id_token\":\"" + idToken(nonce, audience, emailVerified) + "\"}")));
    }

    private static String idToken(String nonce, String audience, boolean emailVerified) {
        Instant now = Instant.now();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(ISSUER)
                .audience(audience)
                .subject(SUBJECT)
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(3600)))
                .claim("nonce", nonce)
                .claim("email", "Asha@Example.com")
                .claim("email_verified", emailVerified)
                .claim("given_name", "Asha")
                .claim("family_name", "Rao")
                .build();
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(KEY.getKeyID()).build(),
                claims);
        try {
            jwt.sign(new RSASSASigner(KEY));
        } catch (JOSEException error) {
            throw new IllegalStateException(error);
        }
        return jwt.serialize();
    }

    private static RSAKey generate() {
        try {
            return new RSAKeyGenerator(2048).keyID("google-test").generate();
        } catch (JOSEException error) {
            throw new IllegalStateException(error);
        }
    }
}
