package com.shopmcp.gateway.controller;

import com.shopmcp.gateway.config.OpenApiConfig;
import com.shopmcp.gateway.dto.request.SignupRequest;
import com.shopmcp.gateway.dto.request.VerificationEmailRequest;
import com.shopmcp.gateway.dto.response.CurrentUserResponse;
import com.shopmcp.gateway.dto.response.SignupResponse;
import com.shopmcp.gateway.service.AuthService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/api/auth")
@Tag(name = "Authentication", description = "Sign in with the Authorize button, which opens Google's account "
        + "chooser. Email sign-up and its verification email are below; email accounts sign in from the ShopMCP apps.")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/signup")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Sign up with email and password",
            description = "Creates a customer account and emails a verification link. The account can sign in "
                    + "once the link is opened.")
    public Mono<SignupResponse> signup(@Valid @RequestBody SignupRequest request) {
        return authService.signup(request);
    }

    @PostMapping("/signup/verification-email")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(summary = "Resend the verification email",
            description = "Sends the email verification link again for an account that is not verified yet.")
    public Mono<Void> resendVerificationEmail(@Valid @RequestBody VerificationEmailRequest request) {
        return authService.resendVerificationEmail(request);
    }

    @GetMapping("/me")
    @Operation(summary = "Return the currently authenticated user",
            description = "The caller's id, email, name, roles and the effective permissions the gateway grants. "
                    + "Makes no downstream call.")
    @SecurityRequirement(name = OpenApiConfig.OAUTH2)
    @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
    public Mono<CurrentUserResponse> me(@Parameter(hidden = true) Mono<JwtAuthenticationToken> authentication) {
        return authentication.map(token -> authService.currentUser(token.getToken()));
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Log out", description = "Revokes every refresh token of the caller.")
    @SecurityRequirement(name = OpenApiConfig.OAUTH2)
    @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
    public Mono<Void> logout(@Parameter(hidden = true) Mono<JwtAuthenticationToken> authentication) {
        return authentication.map(JwtAuthenticationToken::getName).flatMap(authService::logout);
    }
}
