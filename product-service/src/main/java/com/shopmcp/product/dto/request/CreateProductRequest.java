package com.shopmcp.product.dto.request;

import com.shopmcp.product.validation.ProductConstraints;
import com.shopmcp.product.validation.UniqueAttributeNames;
import com.shopmcp.product.validation.ValidPricing;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;
import org.hibernate.validator.constraints.UUID;

@ValidPricing
public record CreateProductRequest(
        @NotBlank @Pattern(regexp = ProductConstraints.SKU_PATTERN) String sku,
        @NotBlank @Size(min = ProductConstraints.PRODUCT_NAME_MIN, max = ProductConstraints.PRODUCT_NAME_MAX)
        String name,
        @Size(max = ProductConstraints.DESCRIPTION_MAX) String description,
        @Size(max = ProductConstraints.BRAND_MAX) String brand,
        @NotNull @DecimalMin(ProductConstraints.MIN_PRICE) @DecimalMax(ProductConstraints.MAX_PRICE)
        @Digits(integer = ProductConstraints.PRICE_INTEGER_DIGITS, fraction = ProductConstraints.PRICE_FRACTION_DIGITS)
        BigDecimal price,
        @DecimalMin(ProductConstraints.MIN_PRICE) @DecimalMax(ProductConstraints.MAX_PRICE)
        @Digits(integer = ProductConstraints.PRICE_INTEGER_DIGITS, fraction = ProductConstraints.PRICE_FRACTION_DIGITS)
        BigDecimal mrp,
        @NotBlank @UUID String categoryId,
        @NotNull @Min(0) @Max(ProductConstraints.MAX_INITIAL_STOCK) Integer initialStock,
        @Min(0) @Max(ProductConstraints.MAX_LOW_STOCK_THRESHOLD) Integer lowStockThreshold,
        @Size(max = ProductConstraints.MAX_ATTRIBUTES) @UniqueAttributeNames
        List<@Valid @NotNull ProductAttributeRequest> attributes) implements PricedRequest {
}
