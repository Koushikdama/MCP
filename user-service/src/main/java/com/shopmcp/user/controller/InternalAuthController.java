package com.shopmcp.user.controller;

import com.shopmcp.user.dto.request.FederatedSessionRequest;
import com.shopmcp.user.dto.request.SessionRequest;
import com.shopmcp.user.dto.request.SignupRequest;
import com.shopmcp.user.dto.response.FederatedSessionResponse;
import com.shopmcp.user.dto.response.SessionResponse;
import com.shopmcp.user.dto.response.SessionStatusResponse;
import com.shopmcp.user.dto.response.UserResponse;
import com.shopmcp.user.service.AuthService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/internal/auth")
@Tag(name = "internal")
public class InternalAuthController {

    private final AuthService authService;

    public InternalAuthController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/accounts")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create an account",
            description = "Creates the Firebase user, unverified, and profile with the USER role. "
                    + "Used by api-gateway signup.")
    public Mono<UserResponse> createAccount(@Valid @RequestBody SignupRequest request) {
        return authService.signup(request);
    }

    @PostMapping("/sessions")
    @Operation(summary = "Establish a session",
            description = "Checks the account after Firebase accepted the credentials or refresh token, "
                    + "requires a verified email on sign-in, syncs stale claims and records the login. "
                    + "Used by api-gateway.")
    public Mono<SessionResponse> establishSession(@Valid @RequestBody SessionRequest request) {
        return authService.establishSession(request);
    }

    @PostMapping("/federated-sessions")
    @Operation(summary = "Establish a federated session",
            description = "Resolves or provisions the user behind a verified Google identity, links it, "
                    + "records the login and returns a Firebase custom token. Used by api-gateway.")
    public Mono<FederatedSessionResponse> establishFederatedSession(
            @Valid @RequestBody FederatedSessionRequest request) {
        return authService.establishFederatedSession(request);
    }

    @GetMapping("/users/{userId}/session-status")
    @Operation(summary = "Session status", description = "Returns when the user's tokens became valid (epoch "
            + "seconds; tokens signed in earlier are revoked) and whether the account is disabled. Used by "
            + "api-gateway to reject tokens after logout.")
    public Mono<SessionStatusResponse> sessionStatus(@PathVariable String userId) {
        return authService.sessionStatus(userId);
    }

    @PostMapping("/users/{userId}/revocations")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Revoke sessions", description = "Revokes every Firebase refresh token of the user.")
    public Mono<Void> revokeSessions(@PathVariable String userId) {
        return authService.revokeSessions(userId);
    }
}
