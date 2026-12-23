package com.shopmcp.user.controller;

import com.shopmcp.user.config.OpenApiConfig;
import com.shopmcp.user.dto.request.ChangePasswordRequest;
import com.shopmcp.user.dto.request.UpdateProfileRequest;
import com.shopmcp.user.dto.response.UserResponse;
import com.shopmcp.user.security.CurrentUserResolver;
import com.shopmcp.user.service.UserProfileService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/api/users/me")
@Tag(name = "profile")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
public class UserController {

    private final UserProfileService userProfileService;
    private final CurrentUserResolver currentUserResolver;

    public UserController(UserProfileService userProfileService, CurrentUserResolver currentUserResolver) {
        this.userProfileService = userProfileService;
        this.currentUserResolver = currentUserResolver;
    }

    @GetMapping
    @Operation(summary = "Get my profile", description = "Returns the caller's profile with current roles.")
    public Mono<UserResponse> me() {
        return currentUserResolver.currentUserId().flatMap(userProfileService::me);
    }

    @PutMapping
    @Operation(summary = "Update my profile", description = "Replaces first name, last name and phone.")
    public Mono<UserResponse> update(@Valid @RequestBody UpdateProfileRequest request) {
        return currentUserResolver.currentUserId()
                .flatMap(userId -> userProfileService.updateProfile(userId, request));
    }

    @PutMapping("/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Change my password", description = "Verifies the current password and signs out everywhere.")
    public Mono<Void> changePassword(@Valid @RequestBody ChangePasswordRequest request) {
        return currentUserResolver.currentUserId()
                .flatMap(userId -> userProfileService.changePassword(userId, request));
    }
}
