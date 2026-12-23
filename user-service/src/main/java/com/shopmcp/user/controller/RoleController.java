package com.shopmcp.user.controller;

import com.shopmcp.user.config.OpenApiConfig;
import com.shopmcp.user.dto.request.CreateRoleRequest;
import com.shopmcp.user.dto.request.RoleHolderSearchRequest;
import com.shopmcp.user.dto.request.RoleSearchRequest;
import com.shopmcp.user.dto.request.UpdateRoleRequest;
import com.shopmcp.user.dto.response.ManagedUserSummaryResponse;
import com.shopmcp.user.dto.response.PageResponse;
import com.shopmcp.user.dto.response.RoleResponse;
import com.shopmcp.user.security.CurrentUserResolver;
import com.shopmcp.user.service.RoleService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.net.URI;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping(RoleController.BASE_PATH)
@Tag(name = "roles")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
public class RoleController {

    static final String BASE_PATH = "/api/roles";

    private final RoleService roleService;
    private final CurrentUserResolver currentUserResolver;

    public RoleController(RoleService roleService, CurrentUserResolver currentUserResolver) {
        this.roleService = roleService;
        this.currentUserResolver = currentUserResolver;
    }

    @GetMapping
    @Operation(summary = "List or search roles", description = "Lists system and custom roles.")
    public Mono<PageResponse<RoleResponse>> list(@Valid @ParameterObject @ModelAttribute RoleSearchRequest request) {
        return roleService.list(request);
    }

    @GetMapping("/{roleId}")
    @Operation(summary = "Get one role", description = "Returns a role with its permissions and holder count.")
    public Mono<RoleResponse> get(@PathVariable String roleId) {
        return roleService.get(roleId);
    }

    @PostMapping
    @Operation(summary = "Create a custom role", description = "Creates a role from catalog permissions.")
    public Mono<ResponseEntity<RoleResponse>> create(@Valid @RequestBody CreateRoleRequest request) {
        return currentUserResolver.currentUser()
                .flatMap(actor -> roleService.create(actor, request))
                .map(role -> ResponseEntity.created(URI.create(BASE_PATH + "/" + role.id())).body(role));
    }

    @PutMapping("/{roleId}")
    @Operation(summary = "Update a custom role", description = "Replaces the description and permission set.")
    public Mono<RoleResponse> update(@PathVariable String roleId, @Valid @RequestBody UpdateRoleRequest request) {
        return currentUserResolver.currentUser().flatMap(actor -> roleService.update(actor, roleId, request));
    }

    @DeleteMapping("/{roleId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Delete a custom role", description = "Deletes a custom role nobody holds.")
    public Mono<Void> delete(@PathVariable String roleId) {
        return currentUserResolver.currentUser().flatMap(actor -> roleService.delete(actor, roleId));
    }

    @GetMapping("/{roleId}/users")
    @Operation(summary = "List role holders", description = "Lists the users holding a role.")
    public Mono<PageResponse<ManagedUserSummaryResponse>> holders(@PathVariable String roleId,
            @Valid @ParameterObject @ModelAttribute RoleHolderSearchRequest request) {
        return roleService.holders(roleId, request);
    }
}
