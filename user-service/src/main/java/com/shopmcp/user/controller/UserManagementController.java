package com.shopmcp.user.controller;

import com.shopmcp.user.config.OpenApiConfig;
import com.shopmcp.user.dto.request.UpdateUserRoleRequest;
import com.shopmcp.user.dto.request.UpdateUserStatusRequest;
import com.shopmcp.user.dto.request.UserSearchRequest;
import com.shopmcp.user.dto.response.ManagedUserDetailResponse;
import com.shopmcp.user.dto.response.ManagedUserSummaryResponse;
import com.shopmcp.user.dto.response.PageResponse;
import com.shopmcp.user.security.CurrentUserResolver;
import com.shopmcp.user.service.RoleAssignmentService;
import com.shopmcp.user.service.UserManagementService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/api/users")
@Tag(name = "users")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
public class UserManagementController {

    private final UserManagementService userManagementService;
    private final RoleAssignmentService roleAssignmentService;
    private final CurrentUserResolver currentUserResolver;

    public UserManagementController(UserManagementService userManagementService,
                                    RoleAssignmentService roleAssignmentService,
                                    CurrentUserResolver currentUserResolver) {
        this.userManagementService = userManagementService;
        this.roleAssignmentService = roleAssignmentService;
        this.currentUserResolver = currentUserResolver;
    }

    @GetMapping
    @Operation(summary = "List or search users", description = "Filters by search text, role and status.")
    public Mono<PageResponse<ManagedUserSummaryResponse>> search(
            @Valid @ParameterObject @ModelAttribute UserSearchRequest request) {
        return userManagementService.search(request);
    }

    @GetMapping("/{userId}")
    @Operation(summary = "Get one user", description = "Returns a user's details, roles and permissions.")
    public Mono<ManagedUserDetailResponse> detail(@PathVariable String userId) {
        return userManagementService.detail(userId);
    }

    @PatchMapping("/{userId}/status")
    @Operation(summary = "Enable or disable a user", description = "Disabling revokes every refresh token.")
    public Mono<ManagedUserDetailResponse> changeStatus(@PathVariable String userId,
                                                        @Valid @RequestBody UpdateUserStatusRequest request) {
        return currentUserResolver.currentUser()
                .flatMap(actor -> userManagementService.changeStatus(actor, userId, request));
    }

    @PatchMapping("/{userId}/roles")
    @Operation(summary = "Grant or revoke a role", description = "Grants or revokes ADMIN or a custom role.")
    public Mono<ManagedUserDetailResponse> changeRole(@PathVariable String userId,
                                                      @Valid @RequestBody UpdateUserRoleRequest request) {
        return currentUserResolver.currentUser()
                .flatMap(actor -> roleAssignmentService.changeUserRole(actor, userId, request));
    }
}
