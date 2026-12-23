package com.shopmcp.gateway.controller;

import com.shopmcp.gateway.dto.request.SigninRequest;
import com.shopmcp.gateway.exception.ErrorCode;
import com.shopmcp.gateway.exception.ShopException;
import com.shopmcp.gateway.oauth2.AuthorizationOutcome;
import com.shopmcp.gateway.oauth2.AuthorizationParameters;
import com.shopmcp.gateway.oauth2.AuthorizationRequest;
import com.shopmcp.gateway.oauth2.AuthorizationService;
import com.shopmcp.gateway.oauth2.GoogleLogin;
import com.shopmcp.gateway.oauth2.GoogleSignInService;
import com.shopmcp.gateway.web.LoginPages;
import com.shopmcp.gateway.web.PageLink;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import org.springframework.http.CacheControl;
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

@RestController
@RequestMapping("/oauth2")
@Tag(name = "oauth2", description = "Authorization code flow with PKCE (S256) for ShopMCP apps")
public class OAuth2AuthorizationController {

    static final String CONTENT_SECURITY_POLICY = "default-src 'none'; style-src 'unsafe-inline'; "
            + "frame-ancestors 'none'; base-uri 'none'";
    private static final MediaType HTML = new MediaType(MediaType.TEXT_HTML, StandardCharsets.UTF_8);
    private static final String REQUEST_ID = "request_id";
    private static final String EXPIRED = "This sign-in request has expired. Go back to the app and start again.";
    private static final String EXPIRED_RESTART = "This sign-in request has expired. Start again to sign in.";
    private static final String START_AGAIN = "Start again";
    private static final String UNAVAILABLE = "Sign-in is temporarily unavailable. Please try again shortly.";
    private static final String GOOGLE_CANCELLED = "Google sign-in was cancelled. Choose a way to sign in.";
    private static final String GOOGLE_UNAVAILABLE = "Google sign-in is not available.";
    private static final String GOOGLE_EMAIL_NOT_VERIFIED = "Google has not verified the email address of this "
            + "Google account. Verify it with Google, then try again.";
    private static final Map<String, String> FRIENDLY_MESSAGES = Map.of(
            ErrorCode.INVALID_CREDENTIALS.name(), "The email or password is incorrect.",
            ErrorCode.ACCOUNT_DISABLED.name(), "This account is disabled.",
            ErrorCode.ACCOUNT_LOCKED.name(), "Too many failed attempts. Try again later.",
            ErrorCode.EMAIL_NOT_VERIFIED.name(), "Verify your email address first. Open the link we emailed "
                    + "you when you signed up, then sign in again.");

    private final AuthorizationService authorizationService;
    private final GoogleSignInService googleSignIn;
    private final LoginPages pages;

    public OAuth2AuthorizationController(AuthorizationService authorizationService,
                                         GoogleSignInService googleSignIn, LoginPages pages) {
        this.authorizationService = authorizationService;
        this.googleSignIn = googleSignIn;
        this.pages = pages;
    }

    @GetMapping("/authorize")
    @Operation(summary = "Start authorization", description = "Validates the client, redirect_uri and PKCE "
            + "code_challenge (S256 only), then shows the ShopMCP sign-in page or, for Google-only clients, "
            + "redirects straight to Google.")
    public Mono<ResponseEntity<String>> authorize(
            @RequestParam(name = "response_type", required = false) String responseType,
            @RequestParam(name = "client_id", required = false) String clientId,
            @RequestParam(name = "redirect_uri", required = false) String redirectUri,
            @RequestParam(name = "code_challenge", required = false) String codeChallenge,
            @RequestParam(name = "code_challenge_method", required = false) String codeChallengeMethod,
            @RequestParam(name = "state", required = false) String state,
            @RequestParam(name = REQUEST_ID, required = false) String requestId) {
        if (clientId == null && requestId != null) {
            return withPending(requestId, this::entry);
        }
        AuthorizationOutcome outcome = authorizationService.start(new AuthorizationParameters(responseType,
                clientId, redirectUri, codeChallenge, codeChallengeMethod, state));
        return Mono.just(switch (outcome) {
            case AuthorizationOutcome.Accepted accepted -> entry(accepted.request());
            case AuthorizationOutcome.Redirect redirect -> redirect(redirect.location());
            case AuthorizationOutcome.Rejected rejected ->
                    html(HttpStatus.BAD_REQUEST, pages.message("Cannot sign in", rejected.message()));
        });
    }

    @PostMapping(path = "/authorize", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    @Operation(summary = "Submit sign-in", description = "Checks the email and password and redirects to the "
            + "client's redirect_uri with a one-time authorization code.")
    public Mono<ResponseEntity<String>> signIn(ServerWebExchange exchange) {
        return exchange.getFormData().flatMap(form -> {
            String requestId = form.getFirst(REQUEST_ID);
            String email = form.getFirst("email");
            String password = form.getFirst("password");
            if (isBlank(email) || isBlank(password)) {
                return withPending(requestId, request -> html(HttpStatus.BAD_REQUEST,
                        pages.signin(request, email, "Enter your email and password.")));
            }
            return submitSignIn(requestId, email.trim(), password);
        });
    }

    @GetMapping("/google")
    @Operation(summary = "Continue with Google", description = "Redirects to Google for a pending request.")
    public Mono<ResponseEntity<String>> google(@RequestParam(name = REQUEST_ID, required = false) String requestId) {
        if (!googleSignIn.enabled()) {
            return Mono.just(html(HttpStatus.NOT_FOUND, pages.message("Cannot sign in", GOOGLE_UNAVAILABLE)));
        }
        return withPending(requestId, request -> redirect(googleSignIn.start(request)));
    }

    @GetMapping("/google/callback")
    @Operation(summary = "Google callback", description = "Completes the Google sign-in and redirects to the "
            + "client's redirect_uri with a one-time authorization code.")
    public Mono<ResponseEntity<String>> googleCallback(
            @RequestParam(name = "state", required = false) String state,
            @RequestParam(name = "code", required = false) String code,
            @RequestParam(name = "error", required = false) String error) {
        return googleSignIn.takeLogin(state)
                .map(login -> error != null || isBlank(code) ? googleCancelled(login.requestId())
                        : completeGoogle(login, code))
                .orElseGet(() -> Mono.just(expiredPage(authorizationService.restartUriForGoogleState(state))));
    }

    @PostMapping(path = "/cancel", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    @Operation(summary = "Cancel sign-in", description = "Redirects to the client with error=access_denied.")
    public Mono<ResponseEntity<String>> cancel(ServerWebExchange exchange) {
        return exchange.getFormData().flatMap(form -> {
            String requestId = form.getFirst(REQUEST_ID);
            return authorizationService.cancel(requestId)
                    .map(OAuth2AuthorizationController::redirect)
                    .switchIfEmpty(Mono.fromSupplier(() -> expired(requestId)));
        });
    }

    private Mono<ResponseEntity<String>> submitSignIn(String requestId, String email, String password) {
        return authorizationService.signIn(requestId, new SigninRequest(email, password))
                .map(OAuth2AuthorizationController::redirect)
                .onErrorResume(ShopException.class, error -> withPending(requestId,
                        request -> html(statusFor(error), pages.signin(request, email, friendly(error)))))
                .switchIfEmpty(Mono.fromSupplier(() -> expired(requestId)));
    }

    private Mono<ResponseEntity<String>> completeGoogle(GoogleLogin login, String code) {
        return googleSignIn.complete(login, code)
                .map(OAuth2AuthorizationController::redirect)
                .onErrorResume(ShopException.class, error -> withPending(login.requestId(),
                        request -> html(statusFor(error), googleFailure(request, friendlyForGoogle(error)))))
                .switchIfEmpty(Mono.fromSupplier(() -> expired(login.requestId())));
    }

    private ResponseEntity<String> entry(AuthorizationRequest request) {
        if (request.googleOnly() && googleSignIn.enabled()) {
            return redirect(googleSignIn.start(request));
        }
        return html(HttpStatus.OK, pages.signin(request, null, null));
    }

    private Mono<ResponseEntity<String>> googleCancelled(String requestId) {
        return authorizationService.pending(requestId)
                .flatMap(request -> request.googleOnly()
                        ? authorizationService.cancel(requestId).map(OAuth2AuthorizationController::redirect)
                        : Mono.just(html(HttpStatus.OK, pages.signin(request, null, GOOGLE_CANCELLED))))
                .switchIfEmpty(Mono.fromSupplier(() -> expired(requestId)));
    }

    private String googleFailure(AuthorizationRequest request, String message) {
        return request.googleOnly() ? pages.message("Cannot sign in", message) : pages.signin(request, null, message);
    }

    private Mono<ResponseEntity<String>> withPending(String requestId,
                                                     Function<AuthorizationRequest, ResponseEntity<String>> page) {
        return authorizationService.pending(requestId)
                .map(page)
                .switchIfEmpty(Mono.fromSupplier(() -> expired(requestId)));
    }

    private static String friendly(ShopException error) {
        if (error.getStatus().is5xxServerError()) {
            return UNAVAILABLE;
        }
        return FRIENDLY_MESSAGES.getOrDefault(error.getCode(), error.getMessage());
    }

    private static String friendlyForGoogle(ShopException error) {
        if (ErrorCode.EMAIL_NOT_VERIFIED.name().equals(error.getCode())) {
            return GOOGLE_EMAIL_NOT_VERIFIED;
        }
        return friendly(error);
    }

    private static HttpStatus statusFor(ShopException error) {
        return error.getStatus().is5xxServerError() ? HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.BAD_REQUEST;
    }

    private ResponseEntity<String> expired(String requestId) {
        return expiredPage(authorizationService.restartUri(requestId));
    }

    private ResponseEntity<String> expiredPage(Optional<String> restartUri) {
        return restartUri
                .map(uri -> html(HttpStatus.BAD_REQUEST, pages.message("Sign-in expired", EXPIRED_RESTART,
                        new PageLink(START_AGAIN, uri))))
                .orElseGet(() -> html(HttpStatus.BAD_REQUEST, pages.message("Sign-in expired", EXPIRED)));
    }

    static ResponseEntity<String> html(HttpStatus status, String body) {
        return ResponseEntity.status(status)
                .contentType(HTML)
                .cacheControl(CacheControl.noStore())
                .header("Content-Security-Policy", CONTENT_SECURITY_POLICY)
                .body(body);
    }

    private static ResponseEntity<String> redirect(String location) {
        return ResponseEntity.status(HttpStatus.FOUND)
                .location(URI.create(location))
                .cacheControl(CacheControl.noStore())
                .build();
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
