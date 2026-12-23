package com.shopmcp.user.controller;

import com.shopmcp.user.config.OpenApiConfig;
import com.shopmcp.user.dto.response.PermissionResponse;
import com.shopmcp.user.service.RoleService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;

@RestController
@RequestMapping("/api/permissions")
@Tag(name = "roles")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
public class PermissionController {

    private final RoleService roleService;

    public PermissionController(RoleService roleService) {
        this.roleService = roleService;
    }

    @GetMapping
    @Operation(summary = "List the permission catalog", description = "Every permission a custom role may hold.")
    public Flux<PermissionResponse> catalog() {
        return roleService.catalog();
    }
}
