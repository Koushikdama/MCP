package com.shopmcp.gateway.service;

import com.shopmcp.gateway.access.AccessPolicy;
import com.shopmcp.gateway.client.IdentityToolkitClient;
import com.shopmcp.gateway.client.UserAuthClient;
import com.shopmcp.gateway.client.dto.FederatedSessionRequest;
import com.shopmcp.gateway.client.dto.FirebaseSession;
import com.shopmcp.gateway.client.dto.SessionResponse;
import com.shopmcp.gateway.dto.request.SigninRequest;
import com.shopmcp.gateway.dto.request.SignupRequest;
import com.shopmcp.gateway.dto.request.VerificationEmailRequest;
import com.shopmcp.gateway.dto.response.CurrentUserResponse;
import com.shopmcp.gateway.dto.response.SignupResponse;
import com.shopmcp.gateway.dto.response.TokenResponse;
import com.shopmcp.gateway.exception.ErrorCode;
import com.shopmcp.gateway.exception.ShopException;
import com.shopmcp.gateway.google.GoogleIdentity;
import com.shopmcp.gateway.security.ShopClaims;
import com.shopmcp.gateway.session.SessionGuard;
import com.shopmcp.gateway.verification.EmailLinkSigner;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);
    private static final String USER_NOT_FOUND = "USER_NOT_FOUND";
    private static final String EMAIL_CLAIM = "email";
    private static final String NAME_CLAIM = "name";
    private static final String EMAIL_VERIFIED_CLAIM = "email_verified";

    private final IdentityToolkitClient identityToolkit;
    private final UserAuthClient userAuthClient;
    private final AccessPolicy accessPolicy;
    private final EmailLinkSigner linkSigner;
    private final SessionGuard sessionGuard;

    public AuthService(IdentityToolkitClient identityToolkit, UserAuthClient userAuthClient,
                       AccessPolicy accessPolicy, EmailLinkSigner linkSigner, SessionGuard sessionGuard) {
        this.identityToolkit = identityToolkit;
        this.userAuthClient = userAuthClient;
        this.accessPolicy = accessPolicy;
        this.linkSigner = linkSigner;
        this.sessionGuard = sessionGuard;
    }

    public Mono<SignupResponse> signup(SignupRequest request) {
        String email = normalize(request.email());
        return userAuthClient.createAccount(new SignupRequest(request.firstName(), request.lastName(), email,
                        request.password(), request.phone()))
                .doOnNext(account -> log.atInfo().setMessage("Account created")
                        .addKeyValue("userId", account.id()).log())
                .flatMap(account -> verificationSent(email, request.password())
                        .map(sent -> new SignupResponse(account.id(), account.email(), false, sent)));
    }

    public Mono<Void> resendVerificationEmail(VerificationEmailRequest request) {
        String email = normalize(request.email());
        return identityToolkit.signInWithPassword(email, request.password())
                .flatMap(session -> identityToolkit.sendEmailVerification(session.idToken(),
                        linkSigner.continueUrl(email)))
                .doOnSuccess(done -> log.atInfo().setMessage("Verification email resent").log());
    }

    public Mono<TokenResponse> signInWithGoogle(GoogleIdentity identity) {
        return userAuthClient.federatedSession(new FederatedSessionRequest(FederatedSessionRequest.GOOGLE,
                        identity.subject(), normalize(identity.email()), identity.emailVerified(),
                        identity.firstName(), identity.lastName()))
                .flatMap(federated -> identityToolkit.signInWithCustomToken(federated.customToken(),
                                federated.user().id())
                        .map(session -> new TokenResponse(session.idToken(), session.refreshToken(),
                                TokenResponse.BEARER, session.expiresInSeconds(), federated.user())))
                .doOnNext(response -> sessionGuard.forget(response.user().id()))
                .doOnNext(response -> log.atInfo().setMessage("User signed in with Google")
                        .addKeyValue("userId", response.user().id()).log());
    }

    public Mono<TokenResponse> signin(SigninRequest request) {
        return identityToolkit.signInWithPassword(normalize(request.email()), request.password())
                .flatMap(session -> establish(session, true, ErrorCode.INVALID_CREDENTIALS))
                .doOnNext(response -> log.atInfo().setMessage("User signed in")
                        .addKeyValue("userId", response.user().id()).log());
    }

    public Mono<TokenResponse> refresh(String refreshToken) {
        return identityToolkit.refresh(refreshToken)
                .flatMap(session -> establish(session, false, ErrorCode.INVALID_REFRESH_TOKEN));
    }

    public CurrentUserResponse currentUser(Jwt jwt) {
        List<String> roles = jwt.getClaimAsStringList(ShopClaims.ROLES);
        return new CurrentUserResponse(jwt.getSubject(), jwt.getClaimAsString(EMAIL_CLAIM),
                jwt.getClaimAsString(NAME_CLAIM), Boolean.TRUE.equals(jwt.getClaimAsBoolean(EMAIL_VERIFIED_CLAIM)),
                roles == null ? List.of() : roles.stream().sorted().toList(),
                accessPolicy.effectivePermissions(jwt).stream().sorted().toList());
    }

    public Mono<Void> logout(String userId) {
        return userAuthClient.revokeSessions(userId)
                .doOnSuccess(done -> sessionGuard.forget(userId))
                .doOnSuccess(done -> log.atInfo().setMessage("User logged out").addKeyValue("userId", userId).log());
    }

    private Mono<Boolean> verificationSent(String email, String password) {
        return identityToolkit.signInWithPassword(email, password)
                .flatMap(session -> identityToolkit.sendEmailVerification(session.idToken(),
                        linkSigner.continueUrl(email)))
                .thenReturn(true)
                .onErrorResume(ShopException.class, error -> {
                    log.atWarn().setMessage("Verification email not sent")
                            .addKeyValue("code", error.getCode()).log();
                    return Mono.just(false);
                });
    }

    private Mono<TokenResponse> establish(FirebaseSession session, boolean signIn, ErrorCode unknownUser) {
        return userAuthClient.establishSession(session.uid(), signIn)
                .onErrorMap(ShopException.class, error -> USER_NOT_FOUND.equals(error.getCode())
                        ? new ShopException(unknownUser, unknownUserDetail(unknownUser)) : error)
                .flatMap(established -> currentSession(session, established)
                        .map(current -> new TokenResponse(current.idToken(), current.refreshToken(),
                                TokenResponse.BEARER, current.expiresInSeconds(), established.user())))
                .doOnNext(response -> sessionGuard.forget(session.uid()));
    }

    private Mono<FirebaseSession> currentSession(FirebaseSession session, SessionResponse established) {
        return established.claimsChanged() ? identityToolkit.refresh(session.refreshToken()) : Mono.just(session);
    }

    private static String unknownUserDetail(ErrorCode code) {
        return code == ErrorCode.INVALID_CREDENTIALS ? "The email or password is incorrect."
                : "The refresh token is invalid or expired.";
    }

    private static String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
