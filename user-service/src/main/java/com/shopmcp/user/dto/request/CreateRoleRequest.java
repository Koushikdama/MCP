package com.shopmcp.user.dto.request;

import com.shopmcp.user.validation.RoleText;
import com.shopmcp.user.validation.ValidationPatterns;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;

public record CreateRoleRequest(
        @NotBlank @Pattern(regexp = ValidationPatterns.ROLE_NAME) String name,
        @Size(max = 255) String description,
        @NotNull List<String> permissions) {

    public CreateRoleRequest {
        name = name == null ? null : name.trim();
        description = RoleText.normalizeDescription(description);
    }
}
