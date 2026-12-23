package com.shopmcp.user.dto.request;

import com.shopmcp.user.entity.UserStatus;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record UpdateUserStatusRequest(@NotNull UserStatus status, @Size(max = 255) String reason) {
}
