package com.shopmcp.product.dto.request;

import com.shopmcp.product.validation.ProductConstraints;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.hibernate.validator.constraints.UUID;

public record ProductBatchRequest(
        @NotEmpty @Size(max = ProductConstraints.BATCH_MAX) List<@NotBlank @UUID String> productIds) {
}
