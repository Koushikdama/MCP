package com.shopmcp.user.controller;

import com.shopmcp.user.dto.request.ChangeRoleRequest;
import com.shopmcp.user.dto.request.InternalUserSearchRequest;
import com.shopmcp.user.dto.response.InternalAddressResponse;
import com.shopmcp.user.dto.response.ManagedUserSummaryResponse;
import com.shopmcp.user.dto.response.PageResponse;
import com.shopmcp.user.dto.response.UserCountsResponse;
import com.shopmcp.user.dto.response.UserSummaryResponse;
import com.shopmcp.user.security.GatewayHeaders;
import com.shopmcp.user.service.InternalUserService;
import com.shopmcp.user.service.RoleAssignmentService;
import com.shopmcp.user.service.UserManagementService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.time.Instant;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/internal/users")
@Tag(name = "internal")
public class InternalUserController {

    private final InternalUserService internalUserService;
    private final RoleAssignmentService roleAssignmentService;
    private final UserManagementService userManagementService;

    public InternalUserController(InternalUserService internalUserService,
                                  RoleAssignmentService roleAssignmentService,
                                  UserManagementService userManagementService) {
        this.internalUserService = internalUserService;
        this.roleAssignmentService = roleAssignmentService;
        this.userManagementService = userManagementService;
    }

    @GetMapping("/admins")
    @Operation(summary = "List active admins", description = "Active holders of the system ADMIN role.")
    public Flux<UserSummaryResponse> admins() {
        return internalUserService.activeAdmins();
    }

    @PostMapping("/search")
    @Operation(summary = "Search users", description = "Used by the platform dashboard in order-service.")
    public Mono<PageResponse<ManagedUserSummaryResponse>> search(
            @Valid @RequestBody InternalUserSearchRequest request) {
        return userManagementService.find(request);
    }

    @GetMapping("/summary")
    @Operation(summary = "User counts", description = "Totals by status and sign-ups in a period.")
    public Mono<UserCountsResponse> counts(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
        return userManagementService.counts(from, to);
    }

    @GetMapping("/{userId}")
    @Operation(summary = "Get a user summary", description = "Used by notification-service.")
    public Mono<UserSummaryResponse> summary(@PathVariable String userId) {
        return internalUserService.summary(userId);
    }

    @GetMapping("/{userId}/addresses/{addressId}")
    @Operation(summary = "Get an address snapshot", description = "Used by order-service at checkout.")
    public Mono<InternalAddressResponse> address(@PathVariable String userId, @PathVariable String addressId) {
        return internalUserService.address(userId, addressId);
    }

    @PostMapping("/{userId}/roles")
    @Operation(summary = "Grant or revoke VENDOR", description = "Idempotent. Used by vendor-service.")
    public Mono<UserSummaryResponse> changeVendorRole(@PathVariable String userId,
            @RequestHeader(name = GatewayHeaders.USER_ID, required = false) String actorId,
            @Valid @RequestBody ChangeRoleRequest request) {
        return roleAssignmentService.changeVendorRole(actorId, userId, request);
    }
}
