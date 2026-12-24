package com.shopmcp.order.dto.request;

import com.shopmcp.order.entity.ReturnReason;
import com.shopmcp.order.validation.RequestPatterns;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CreateReturnRequest(
        @NotBlank @Pattern(regexp = RequestPatterns.UUID, message = RequestPatterns.UUID_MESSAGE) String orderId,
        @NotBlank @Pattern(regexp = RequestPatterns.UUID, message = RequestPatterns.UUID_MESSAGE) String itemId,
        @NotNull @Min(1) Integer quantity,
        @NotNull ReturnReason reason,
        @Size(max = 1000) String comment) {
}
