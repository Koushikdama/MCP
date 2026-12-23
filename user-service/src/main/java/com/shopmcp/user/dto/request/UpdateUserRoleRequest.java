package com.shopmcp.user.dto.request;

import com.shopmcp.user.entity.RoleAction;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record UpdateUserRoleRequest(@NotBlank @Size(max = 40) String role, @NotNull RoleAction action) {
}
