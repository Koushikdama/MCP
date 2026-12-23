package com.shopmcp.inventory.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.hibernate.validator.constraints.UUID;

public record AvailabilityRequest(
        @NotEmpty @Size(max = 100) List<@NotBlank @UUID String> productIds) {
}
