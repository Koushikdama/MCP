package com.shopmcp.order.entity;

import com.shopmcp.order.util.Money;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;

public record VendorEarning(String id, String vendorId, String orderId, String orderNumber, String productName,
                            BigDecimal gross, BigDecimal commissionPercent, BigDecimal commission, BigDecimal net,
                            String currency, EarningStatus status, Instant availableAt, String payoutId,
                            Instant createdAt, Instant updatedAt) {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    public static VendorEarning of(Order order, OrderItem item, BigDecimal commissionPercent, Instant availableAt,
                                   Instant now) {
        BigDecimal gross = item.getLineTotal();
        BigDecimal commission = commissionOn(gross, commissionPercent);
        return new VendorEarning(item.getId(), item.getVendorId(), order.getId(), order.getOrderNumber(),
                item.getProductName(), gross, commissionPercent, commission, gross.subtract(commission),
                order.getCurrency(), EarningStatus.UNPAID, availableAt, null, now, now);
    }

    public boolean isOpen() {
        return status == EarningStatus.UNPAID || status == EarningStatus.ON_HOLD;
    }

    public VendorEarning onHold(Instant now) {
        return with(gross, EarningStatus.ON_HOLD, payoutId, now);
    }

    public VendorEarning released(Instant now) {
        return with(gross, EarningStatus.UNPAID, payoutId, now);
    }

    public VendorEarning reducedTo(BigDecimal keptGross, Instant now) {
        return with(keptGross, keptGross.signum() == 0 ? EarningStatus.REVERSED : EarningStatus.UNPAID, payoutId, now);
    }

    public VendorEarning paid(String newPayoutId, Instant now) {
        return with(gross, EarningStatus.PAID, newPayoutId, now);
    }

    private VendorEarning with(BigDecimal newGross, EarningStatus newStatus, String newPayoutId, Instant now) {
        BigDecimal newCommission = commissionOn(newGross, commissionPercent);
        return new VendorEarning(id, vendorId, orderId, orderNumber, productName, newGross, commissionPercent,
                newCommission, newGross.subtract(newCommission), currency, newStatus, availableAt, newPayoutId,
                createdAt, now);
    }

    private static BigDecimal commissionOn(BigDecimal gross, BigDecimal percent) {
        return gross.multiply(percent).divide(HUNDRED, Money.SCALE, RoundingMode.HALF_UP);
    }
}
