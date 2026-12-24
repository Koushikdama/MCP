package com.shopmcp.order.dto.request;

import com.shopmcp.order.entity.SupportQueryType;
import com.shopmcp.order.validation.RequestPatterns;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CreateSupportQueryRequest(
        @NotNull SupportQueryType type,
        @NotBlank @Size(max = 150) String subject,
        @NotBlank @Size(max = 2000) String message,
        @Pattern(regexp = RequestPatterns.UUID, message = RequestPatterns.UUID_MESSAGE) String orderId) {
}
