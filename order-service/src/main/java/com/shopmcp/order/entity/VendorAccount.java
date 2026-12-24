package com.shopmcp.order.entity;

import com.shopmcp.order.util.Money;
import java.math.BigDecimal;
import java.time.Instant;

public record VendorAccount(String vendorId, BigDecimal unpaid, BigDecimal paid, BigDecimal commission,
                            Instant updatedAt) {

    public static VendorAccount empty(String vendorId) {
        BigDecimal zero = Money.normalize(BigDecimal.ZERO);
        return new VendorAccount(vendorId, zero, zero, zero, null);
    }
}
