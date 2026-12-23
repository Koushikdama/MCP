package com.shopmcp.gateway.controller;

import com.shopmcp.gateway.dto.request.VerificationEmailRequest;
import com.shopmcp.gateway.exception.ErrorCode;
import com.shopmcp.gateway.exception.ShopException;
import com.shopmcp.gateway.service.AuthService;
import com.shopmcp.gateway.verification.EmailLinkSigner;
import com.shopmcp.gateway.verification.EmailVerificationService;
import com.shopmcp.gateway.verification.VerificationOutcome;
import com.shopmcp.gateway.web.LoginPages;
import io.swagger.v3.oas.annotations.Hidden;
import java.time.Duration;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

@Hidden
@RestController
@RequestMapping(EmailLinkSigner.ACTION_PATH)
public class EmailActionController {

    private static final String VERIFIED = "Your email address is verified. You can sign in now.";
    private static final String INVALID = "This verification link is not valid or was already used. "
            + "If you already verified your email address, you can sign in.";
    private static final String EXPIRED = "This verification link has expired. Enter your password and we will "
            + "email you a new link.";
    private static final String UNAVAILABLE = "Email verification is temporarily unavailable. Please try again "
            + "shortly.";
    private static final Map<String, String> RESEND_MESSAGES = Map.of(
            ErrorCode.INVALID_CREDENTIALS.name(), "The email or password is incorrect.",
            ErrorCode.ACCOUNT_DISABLED.name(), "This account is disabled.",
            ErrorCode.ACCOUNT_LOCKED.name(), "Too many failed attempts. Try again later.",
            ErrorCode.RATE_LIMITED.name(), "Too many verification emails were requested. Try again later.");

    private final EmailVerificationService verificationService;
    private final AuthService authService;
    private final EmailLinkSigner linkSigner;
    private final LoginPages pages;

    public EmailActionController(EmailVerificationService verificationService, AuthService authService,
                                 EmailLinkSigner linkSigner, LoginPages pages) {
        this.verificationService = verificationService;
        this.authService = authService;
        this.linkSigner = linkSigner;
        this.pages = pages;
    }

    @GetMapping
    public Mono<ResponseEntity<String>> handle(@RequestParam(name = "mode", required = false) String mode,
                                               @RequestParam(name = "oobCode", required = false) String oobCode,
                                               @RequestParam(name = "continueUrl", required = false)
                                               String continueUrl) {
        return verificationService.verify(mode, oobCode, continueUrl)
                .map(this::page)
                .onErrorResume(ShopException.class, error -> Mono.just(
                        OAuth2AuthorizationController.html(HttpStatus.SERVICE_UNAVAILABLE,
                                pages.message("Try again later", UNAVAILABLE))));
    }

    @PostMapping(path = "/resend", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    public Mono<ResponseEntity<String>> resend(ServerWebExchange exchange) {
        return exchange.getFormData().flatMap(form -> {
            String email = trimmed(form.getFirst("email"));
            String password = form.getFirst("password");
            if (email.isEmpty() || password == null || password.isEmpty()) {
                return Mono.just(expiredPage(HttpStatus.BAD_REQUEST, email, "Enter your email and password."));
            }
            return authService.resendVerificationEmail(new VerificationEmailRequest(email, password))
                    .then(Mono.fromSupplier(() -> OAuth2AuthorizationController.html(HttpStatus.OK,
                            pages.notice("Check your email", sentMessage(email)))))
                    .onErrorResume(ShopException.class, error -> Mono.just(resendFailed(email, error)));
        });
    }

    private ResponseEntity<String> page(VerificationOutcome outcome) {
        return switch (outcome) {
            case VerificationOutcome.Verified verified ->
                    OAuth2AuthorizationController.html(HttpStatus.OK, pages.notice("Email verified", VERIFIED));
            case VerificationOutcome.Expired expired -> expiredPage(HttpStatus.GONE, expired.email(), null);
            case VerificationOutcome.Invalid invalid ->
                    OAuth2AuthorizationController.html(HttpStatus.BAD_REQUEST, pages.message("Link not valid",
                            INVALID));
        };
    }

    private ResponseEntity<String> resendFailed(String email, ShopException error) {
        if (error.getStatus().is5xxServerError()) {
            return expiredPage(HttpStatus.SERVICE_UNAVAILABLE, email, UNAVAILABLE);
        }
        HttpStatus status = ErrorCode.RATE_LIMITED.name().equals(error.getCode())
                ? HttpStatus.TOO_MANY_REQUESTS : HttpStatus.BAD_REQUEST;
        return expiredPage(status, email, RESEND_MESSAGES.getOrDefault(error.getCode(), error.getMessage()));
    }

    private ResponseEntity<String> expiredPage(HttpStatus status, String email, String error) {
        return OAuth2AuthorizationController.html(status, pages.verificationExpired(email, EXPIRED, error));
    }

    private String sentMessage(String email) {
        return "We sent a new verification link to " + email + ". It works for " + describe(linkSigner.linkTtl())
                + ".";
    }

    private static String describe(Duration ttl) {
        if (ttl.toHours() > 0 && ttl.toMinutesPart() == 0) {
            return ttl.toHours() == 1 ? "1 hour" : ttl.toHours() + " hours";
        }
        return ttl.toMinutes() == 1 ? "1 minute" : ttl.toMinutes() + " minutes";
    }

    private static String trimmed(String value) {
        return value == null ? "" : value.trim();
    }
}
