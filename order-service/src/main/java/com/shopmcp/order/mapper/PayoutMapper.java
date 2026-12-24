package com.shopmcp.order.mapper;

import com.shopmcp.order.dto.response.BalanceResponse;
import com.shopmcp.order.dto.response.EarningResponse;
import com.shopmcp.order.dto.response.PayoutResponse;
import com.shopmcp.order.entity.Payout;
import com.shopmcp.order.entity.VendorAccount;
import com.shopmcp.order.entity.VendorEarning;
import com.shopmcp.order.util.Money;
import java.math.BigDecimal;
import org.springframework.stereotype.Component;

@Component
public class PayoutMapper {

    public PayoutResponse toResponse(Payout payout) {
        return response(payout, null);
    }

    public PayoutResponse toFullResponse(Payout payout) {
        return response(payout, payout.paidBy());
    }

    public EarningResponse toResponse(VendorEarning earning) {
        return new EarningResponse(earning.id(), earning.vendorId(), earning.orderId(), earning.orderNumber(),
                earning.productName(), earning.gross(), earning.commissionPercent(), earning.commission(),
                earning.net(), earning.currency(), earning.status(), earning.availableAt(), earning.payoutId(),
                earning.createdAt());
    }

    public BalanceResponse toBalance(VendorAccount account, String storeName, BigDecimal owedNow,
                                     BigDecimal commissionPercent) {
        return new BalanceResponse(account.vendorId(), storeName, Money.CURRENCY, commissionPercent, owedNow,
                account.unpaid().subtract(owedNow).max(BigDecimal.ZERO), account.paid(), account.commission());
    }

    private static PayoutResponse response(Payout payout, String paidBy) {
        return new PayoutResponse(payout.id(), payout.vendorId(), payout.amount(), payout.gross(),
                payout.commission(), payout.currency(), payout.earningCount(), payout.reference(), payout.note(),
                paidBy, payout.createdAt());
    }
}
