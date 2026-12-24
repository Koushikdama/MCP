package com.shopmcp.product.dto.request;

import com.shopmcp.product.entity.ProductStatus;
import com.shopmcp.product.validation.ProductConstraints;
import com.shopmcp.product.validation.ValidPriceRange;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import org.hibernate.validator.constraints.UUID;

@ValidPriceRange
public record ProductSearchCriteria(
        @Size(min = ProductConstraints.QUERY_MIN, max = ProductConstraints.QUERY_MAX) String q,
        ProductStatus status,
        @UUID String categoryId,
        @UUID String vendorId,
        @DecimalMin(ProductConstraints.MIN_FILTER_PRICE)
        @Digits(integer = ProductConstraints.FILTER_PRICE_INTEGER_DIGITS,
                fraction = ProductConstraints.PRICE_FRACTION_DIGITS)
        BigDecimal minPrice,
        @DecimalMin(ProductConstraints.MIN_FILTER_PRICE)
        @Digits(integer = ProductConstraints.FILTER_PRICE_INTEGER_DIGITS,
                fraction = ProductConstraints.PRICE_FRACTION_DIGITS)
        BigDecimal maxPrice,
        @Min(0) Integer page,
        @Min(1) @Max(ProductConstraints.PAGE_SIZE_MAX) Integer size,
        @Pattern(regexp = ProductConstraints.PRODUCT_SORT_PATTERN) String sort) implements PriceRange {
}
