package com.shopmcp.user.dto.request;

import jakarta.validation.constraints.NotBlank;

public record SessionRequest(@NotBlank String userId, boolean signIn) {
}
