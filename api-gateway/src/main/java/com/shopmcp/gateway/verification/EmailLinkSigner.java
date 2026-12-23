package com.shopmcp.gateway.verification;

import com.shopmcp.gateway.config.EmailVerificationProperties;
import com.shopmcp.gateway.oauth2.OAuth2Properties;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Locale;
import java.util.Optional;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;
import org.springframework.util.MultiValueMap;
import org.springframework.web.util.UriComponentsBuilder;

@Component
public class EmailLinkSigner {

    public static final String ACTION_PATH = "/oauth2/email-action";
    private static final String ALGORITHM = "HmacSHA256";
    private static final String ISSUED = "issued";
    private static final String SIGNATURE = "sig";
    private static final Duration CLOCK_SKEW = Duration.ofMinutes(1);

    private final SecretKeySpec key;
    private final Duration linkTtl;
    private final String actionUrl;
    private final Clock clock;

    public EmailLinkSigner(EmailVerificationProperties properties, OAuth2Properties oauth2, Clock clock) {
        this.key = new SecretKeySpec(properties.signingKey().getBytes(StandardCharsets.UTF_8), ALGORITHM);
        this.linkTtl = properties.linkTtl();
        this.actionUrl = oauth2.issuer() + ACTION_PATH;
        this.clock = clock;
    }

    public Duration linkTtl() {
        return linkTtl;
    }

    public String continueUrl(String email) {
        long issued = clock.instant().getEpochSecond();
        return UriComponentsBuilder.fromUriString(actionUrl)
                .queryParam(ISSUED, issued)
                .queryParam(SIGNATURE, sign(email, issued))
                .build().toUriString();
    }

    public LinkStatus check(String email, String continueUrl) {
        return issuedAt(email, continueUrl)
                .map(this::statusAt)
                .orElse(LinkStatus.INVALID);
    }

    private LinkStatus statusAt(Instant issued) {
        Instant now = clock.instant();
        if (issued.isAfter(now.plus(CLOCK_SKEW))) {
            return LinkStatus.INVALID;
        }
        return now.isAfter(issued.plus(linkTtl)) ? LinkStatus.EXPIRED : LinkStatus.VALID;
    }

    private Optional<Instant> issuedAt(String email, String continueUrl) {
        if (email == null || continueUrl == null || continueUrl.isBlank()) {
            return Optional.empty();
        }
        MultiValueMap<String, String> query = UriComponentsBuilder.fromUriString(continueUrl).build()
                .getQueryParams();
        Optional<Long> issued = parse(query.getFirst(ISSUED));
        String signature = query.getFirst(SIGNATURE);
        if (issued.isEmpty() || signature == null) {
            return Optional.empty();
        }
        boolean authentic = MessageDigest.isEqual(sign(email, issued.get()).getBytes(StandardCharsets.UTF_8),
                signature.getBytes(StandardCharsets.UTF_8));
        return authentic ? issued.map(Instant::ofEpochSecond) : Optional.empty();
    }

    private String sign(String email, long issued) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            byte[] digest = mac.doFinal((normalize(email) + "\n" + issued).getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (GeneralSecurityException unavailable) {
            throw new IllegalStateException("HmacSHA256 is not available", unavailable);
        }
    }

    private static Optional<Long> parse(String value) {
        try {
            return value == null ? Optional.empty() : Optional.of(Long.parseLong(value));
        } catch (NumberFormatException malformed) {
            return Optional.empty();
        }
    }

    private static String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
