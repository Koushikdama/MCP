package com.shopmcp.product.dto.response;

import java.math.BigDecimal;

public record ProductSnapshotResponse(String id, String vendorId, String sku, String name, BigDecimal price,
                                      String currency, String status, boolean purchasable,
                                      String primaryImageUrl) {
}
