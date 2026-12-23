package com.shopmcp.inventory.dto.request;

import com.shopmcp.inventory.validation.DistinctProductIds;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.hibernate.validator.constraints.UUID;

public record CreateReservationRequest(
        @NotBlank @UUID String orderId,
        @NotEmpty @Size(max = 50) @DistinctProductIds List<@Valid @NotNull StockItemRequest> items,
        @Min(1) @Max(60) Integer ttlMinutes) {
}
