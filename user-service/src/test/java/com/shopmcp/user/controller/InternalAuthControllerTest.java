package com.shopmcp.user.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.shopmcp.user.dto.request.FederatedSessionRequest;
import com.shopmcp.user.dto.request.SessionRequest;
import com.shopmcp.user.dto.response.AuthUserResponse;
import com.shopmcp.user.dto.response.FederatedSessionResponse;
import com.shopmcp.user.dto.response.SessionResponse;
import com.shopmcp.user.dto.response.SessionStatusResponse;
import com.shopmcp.user.dto.response.UserResponse;
import com.shopmcp.user.entity.UserStatus;
import com.shopmcp.user.exception.AccountDisabledException;
import com.shopmcp.user.exception.EmailAlreadyExistsException;
import com.shopmcp.user.exception.EmailNotVerifiedException;
import com.shopmcp.user.exception.UserNotFoundException;
import com.shopmcp.user.exception.WeakPasswordException;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import reactor.core.publisher.Mono;

class InternalAuthControllerTest extends ControllerTestSupport {

    private static final String ACCOUNTS = "/internal/auth/accounts";
    private static final String SESSIONS = "/internal/auth/sessions";
    private static final String REVOCATIONS = "/internal/auth/users/user-1/revocations";
    private static final String SIGNUP_BODY = """
            {"firstName":"Asha","lastName":"Rao","email":"asha@example.com","password":"Sunrise@2026",
             "phone":"+919876543210","role":"ADMIN"}""";
    private static final String SESSION_BODY = """
            {"userId":"user-1","signIn":true}""";
    private static final String FEDERATED_SESSIONS = "/internal/auth/federated-sessions";
    private static final String FEDERATED_BODY = """
            {"provider":"google.com","subject":"109876543210987654321","email":"asha@example.com",
             "emailVerified":true,"firstName":"Asha","lastName":"Rao"}""";
    private static final String NOT_VERIFIED_DETAIL =
            "Verify your email address before signing in. Check your inbox for the verification link.";

    @Test
    void createAccountReturnsCreatedUser() {
        Instant now = Instant.parse("2026-10-05T11:20:45Z");
        when(authService.signup(any())).thenReturn(Mono.just(new UserResponse("user-1", "asha@example.com", "Asha",
                "Rao", "+919876543210", UserStatus.ACTIVE, List.of("USER"), List.of(), null, now, now)));

        webTestClient.post().uri(ACCOUNTS)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(SIGNUP_BODY)
                .exchange()
                .expectStatus().isCreated()
                .expectBody()
                .jsonPath("$.id").isEqualTo("user-1")
                .jsonPath("$.roles[0]").isEqualTo("USER")
                .jsonPath("$.permissions").isEmpty()
                .jsonPath("$.lastLoginAt").doesNotExist();
    }

    @Test
    void createAccountValidatesBody() {
        webTestClient.post().uri(ACCOUNTS)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("""
                        {"email":"not-an-email","password":"Sunrise@2026","phone":"98765"}""")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath(PROBLEM_CODE).isEqualTo("VALIDATION_FAILED")
                .jsonPath("$.errors.length()").isEqualTo(3);
        verifyNoInteractions(authService);
    }

    @Test
    void createAccountErrorsUseDocumentedCodes() {
        when(authService.signup(any())).thenReturn(Mono.error(new EmailAlreadyExistsException()));
        webTestClient.post().uri(ACCOUNTS)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(SIGNUP_BODY)
                .exchange()
                .expectStatus().isEqualTo(409)
                .expectBody().jsonPath(PROBLEM_CODE).isEqualTo("EMAIL_ALREADY_EXISTS");

        when(authService.signup(any())).thenReturn(Mono.error(new WeakPasswordException("too weak")));
        webTestClient.post().uri(ACCOUNTS)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(SIGNUP_BODY)
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath(PROBLEM_CODE).isEqualTo("WEAK_PASSWORD");
    }

    @Test
    void establishSessionReturnsUserAndClaimsFlag() {
        when(authService.establishSession(new SessionRequest("user-1", true))).thenReturn(Mono.just(
                new SessionResponse(new AuthUserResponse("user-1", "asha@example.com", "Asha", "Rao",
                        List.of("USER", "SUPPORT_AGENT"), List.of("orders:read", "users:read")), true)));

        webTestClient.post().uri(SESSIONS)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(SESSION_BODY)
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.claimsChanged").isEqualTo(true)
                .jsonPath("$.user.id").isEqualTo("user-1")
                .jsonPath("$.user.email").isEqualTo("asha@example.com")
                .jsonPath("$.user.roles[1]").isEqualTo("SUPPORT_AGENT")
                .jsonPath("$.user.permissions[0]").isEqualTo("orders:read");
        verify(authService).establishSession(new SessionRequest("user-1", true));
    }

    @Test
    void missingSignInIsMalformed() {
        webTestClient.post().uri(SESSIONS)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("""
                        {"userId":"user-1"}""")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath(PROBLEM_CODE).isEqualTo("MALFORMED_REQUEST");
        verifyNoInteractions(authService);
    }

    @Test
    void establishSessionValidatesBody() {
        webTestClient.post().uri(SESSIONS)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("""
                        {"userId":" ","signIn":true}""")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath(PROBLEM_CODE).isEqualTo("VALIDATION_FAILED");
        verifyNoInteractions(authService);
    }

    @Test
    void establishSessionErrorsUseDocumentedCodes() {
        when(authService.establishSession(any())).thenReturn(Mono.error(new UserNotFoundException("user-1")));
        webTestClient.post().uri(SESSIONS)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(SESSION_BODY)
                .exchange()
                .expectStatus().isNotFound()
                .expectBody().jsonPath(PROBLEM_CODE).isEqualTo("USER_NOT_FOUND");

        when(authService.establishSession(any())).thenReturn(Mono.error(new AccountDisabledException()));
        webTestClient.post().uri(SESSIONS)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(SESSION_BODY)
                .exchange()
                .expectStatus().isForbidden()
                .expectBody().jsonPath(PROBLEM_CODE).isEqualTo("ACCOUNT_DISABLED");
    }

    @Test
    void unverifiedPasswordSignInIsForbidden() {
        when(authService.establishSession(any())).thenReturn(Mono.error(new EmailNotVerifiedException()));

        webTestClient.post().uri(SESSIONS)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(SESSION_BODY)
                .exchange()
                .expectStatus().isForbidden()
                .expectBody()
                .jsonPath(PROBLEM_CODE).isEqualTo("EMAIL_NOT_VERIFIED")
                .jsonPath("$.title").isEqualTo("Email not verified")
                .jsonPath("$.detail").isEqualTo(NOT_VERIFIED_DETAIL);
    }

    @Test
    void federatedSessionReturnsCustomTokenAndUser() {
        FederatedSessionRequest expected = new FederatedSessionRequest("google.com", "109876543210987654321",
                "asha@example.com", true, "Asha", "Rao");
        when(authService.establishFederatedSession(expected)).thenReturn(Mono.just(new FederatedSessionResponse(
                "custom-token-value", new AuthUserResponse("user-1", "asha@example.com", "Asha", "Rao",
                List.of("USER"), List.of()), true)));

        webTestClient.post().uri(FEDERATED_SESSIONS)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(FEDERATED_BODY)
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.customToken").isEqualTo("custom-token-value")
                .jsonPath("$.created").isEqualTo(true)
                .jsonPath("$.user.id").isEqualTo("user-1")
                .jsonPath("$.user.email").isEqualTo("asha@example.com")
                .jsonPath("$.user.firstName").isEqualTo("Asha")
                .jsonPath("$.user.lastName").isEqualTo("Rao")
                .jsonPath("$.user.roles[0]").isEqualTo("USER")
                .jsonPath("$.user.permissions").isEmpty();
        verify(authService).establishFederatedSession(expected);
    }

    @Test
    void federatedSessionAcceptsMissingNames() {
        when(authService.establishFederatedSession(any())).thenReturn(Mono.just(new FederatedSessionResponse(
                "custom-token-value", new AuthUserResponse("user-1", "asha@example.com", "asha", null,
                List.of("USER"), List.of()), false)));

        webTestClient.post().uri(FEDERATED_SESSIONS)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("""
                        {"provider":"google.com","subject":"1098","email":"asha@example.com","emailVerified":true}""")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.created").isEqualTo(false)
                .jsonPath("$.user.lastName").doesNotExist();
    }

    @Test
    void federatedSessionRejectsUnsupportedProvider() {
        webTestClient.post().uri(FEDERATED_SESSIONS)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("""
                        {"provider":"facebook.com","subject":"1098","email":"asha@example.com","emailVerified":true}""")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath(PROBLEM_CODE).isEqualTo("VALIDATION_FAILED")
                .jsonPath("$.errors.length()").isEqualTo(1)
                .jsonPath("$.errors[0].field").isEqualTo("provider");
        verifyNoInteractions(authService);
    }

    @Test
    void federatedSessionValidatesBody() {
        String longName = "a".repeat(101);
        String longSubject = "1".repeat(256);
        webTestClient.post().uri(FEDERATED_SESSIONS)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("""
                        {"provider":" ","subject":"%s","email":"not-an-email","emailVerified":true,
                         "firstName":"%s","lastName":"%s"}""".formatted(longSubject, longName, longName))
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath(PROBLEM_CODE).isEqualTo("VALIDATION_FAILED")
                .jsonPath("$.errors[?(@.field == 'provider')]").exists()
                .jsonPath("$.errors[?(@.field == 'subject')]").exists()
                .jsonPath("$.errors[?(@.field == 'email')]").exists()
                .jsonPath("$.errors[?(@.field == 'firstName')]").exists()
                .jsonPath("$.errors[?(@.field == 'lastName')]").exists();
        webTestClient.post().uri(FEDERATED_SESSIONS)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("""
                        {"provider":"google.com","emailVerified":true}""")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath(PROBLEM_CODE).isEqualTo("VALIDATION_FAILED")
                .jsonPath("$.errors.length()").isEqualTo(2);
        verifyNoInteractions(authService);
    }

    @Test
    void federatedSessionErrorsUseDocumentedCodes() {
        when(authService.establishFederatedSession(any())).thenReturn(Mono.error(new EmailNotVerifiedException()));
        webTestClient.post().uri(FEDERATED_SESSIONS)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(FEDERATED_BODY)
                .exchange()
                .expectStatus().isForbidden()
                .expectBody()
                .jsonPath(PROBLEM_CODE).isEqualTo("EMAIL_NOT_VERIFIED")
                .jsonPath("$.detail").isEqualTo(NOT_VERIFIED_DETAIL);

        when(authService.establishFederatedSession(any())).thenReturn(Mono.error(new AccountDisabledException()));
        webTestClient.post().uri(FEDERATED_SESSIONS)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(FEDERATED_BODY)
                .exchange()
                .expectStatus().isForbidden()
                .expectBody().jsonPath(PROBLEM_CODE).isEqualTo("ACCOUNT_DISABLED");
    }

    @Test
    void sessionStatusIsReturned() {
        when(authService.sessionStatus("user-1")).thenReturn(Mono.just(new SessionStatusResponse(1_798_000_000L,
                false)));

        webTestClient.get().uri("/internal/auth/users/user-1/session-status")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.tokensValidAfter").isEqualTo(1_798_000_000L)
                .jsonPath("$.disabled").isEqualTo(false);
    }

    @Test
    void sessionStatusOfUnknownUserIsNotFound() {
        when(authService.sessionStatus("ghost")).thenReturn(Mono.error(new UserNotFoundException("ghost")));

        webTestClient.get().uri("/internal/auth/users/ghost/session-status")
                .exchange()
                .expectStatus().isNotFound()
                .expectBody().jsonPath(PROBLEM_CODE).isEqualTo("USER_NOT_FOUND");
    }

    @Test
    void revocationReturnsNoContent() {
        when(authService.revokeSessions("user-1")).thenReturn(Mono.empty());

        webTestClient.post().uri(REVOCATIONS)
                .exchange()
                .expectStatus().isNoContent()
                .expectBody().isEmpty();
        verify(authService).revokeSessions("user-1");
    }

    @Test
    void publicAuthEndpointsAreGone() {
        webTestClient.post().uri("/api/auth/signin")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("""
                        {"email":"asha@example.com","password":"Sunrise@2026"}""")
                .exchange()
                .expectStatus().isNotFound();
    }
}
