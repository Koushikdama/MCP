package com.shopmcp.user.dto.request;

import com.shopmcp.user.validation.RoleText;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

public record UpdateRoleRequest(@Size(max = 255) String description, @NotNull List<String> permissions) {

    public UpdateRoleRequest {
        description = RoleText.normalizeDescription(description);
    }
}
