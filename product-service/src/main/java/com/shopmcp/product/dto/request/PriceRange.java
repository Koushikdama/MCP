package com.shopmcp.product.dto.request;

import java.math.BigDecimal;

public interface PriceRange {

    BigDecimal minPrice();

    BigDecimal maxPrice();
}
