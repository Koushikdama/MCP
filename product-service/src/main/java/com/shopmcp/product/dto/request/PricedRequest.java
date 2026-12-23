package com.shopmcp.product.dto.request;

import java.math.BigDecimal;

public interface PricedRequest {

    BigDecimal price();

    BigDecimal mrp();
}
