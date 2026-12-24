package com.shopmcp.order.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record SupportMessageRequest(@NotBlank @Size(max = 2000) String message) {
}
