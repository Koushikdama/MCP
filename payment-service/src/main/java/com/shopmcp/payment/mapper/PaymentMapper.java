package com.shopmcp.payment.mapper;

import com.shopmcp.payment.client.dto.ChargeCommand;
import com.shopmcp.payment.client.dto.ChargeResult;
import com.shopmcp.payment.client.dto.RefundCommand;
import com.shopmcp.payment.dto.request.ChargePaymentRequest;
import com.shopmcp.payment.dto.request.RefundPaymentRequest;
import com.shopmcp.payment.dto.response.PaymentDto;
import com.shopmcp.payment.dto.response.PaymentResponse;
import com.shopmcp.payment.dto.response.RefundResponse;
import com.shopmcp.payment.entity.Payment;
import com.shopmcp.payment.entity.PaymentMethod;
import com.shopmcp.payment.entity.PaymentStatus;
import com.shopmcp.payment.entity.Refund;
import com.shopmcp.payment.util.Money;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class PaymentMapper {

    private static final long INITIAL_VERSION = 0L;
    private static final Comparator<Refund> OLDEST_FIRST = Comparator.comparing(Refund::createdAt);

    public PaymentDto toDto(Payment payment) {
        return new PaymentDto(payment.id(), payment.orderId(), payment.userId(), payment.amount(),
                payment.currency(), payment.method(), payment.status(), payment.failureCode(),
                payment.failureReason(), payment.providerReference(), payment.createdAt());
    }

    public PaymentResponse toOwnResponse(Payment payment, List<Refund> refunds) {
        return toResponse(payment, null, refunds);
    }

    public PaymentResponse toResponse(Payment payment, List<Refund> refunds) {
        return toResponse(payment, payment.userId(), refunds);
    }

    public RefundResponse toRefundResponse(Refund refund) {
        return new RefundResponse(refund.id(), refund.amount(), refund.reason(), refund.providerReference(),
                refund.createdAt());
    }

    public ChargeCommand toChargeCommand(ChargePaymentRequest request) {
        boolean card = request.method() == PaymentMethod.CARD;
        return new ChargeCommand(request.idempotencyKey(), Money.normalize(request.amount()), request.currency(),
                request.method(), card ? request.cardToken() : null, card ? null : request.upiId());
    }

    public Payment toNewPayment(String paymentId, ChargePaymentRequest request, ChargeResult result,
                                String upiIdMasked, Instant now) {
        boolean card = request.method() == PaymentMethod.CARD;
        PaymentStatus status = result.approved() ? PaymentStatus.SUCCEEDED : PaymentStatus.FAILED;
        return new Payment(paymentId, request.orderId(), request.userId(), Money.normalize(request.amount()),
                Money.CURRENCY, request.method(), status, result.failureCode(), result.failureReason(),
                result.providerReference(), card ? result.cardBrand() : null, card ? result.cardLast4() : null,
                card ? null : upiIdMasked, request.idempotencyKey(), Money.normalize(BigDecimal.ZERO), null, now,
                now, INITIAL_VERSION);
    }

    public RefundCommand toRefundCommand(Payment payment, RefundPaymentRequest request) {
        return new RefundCommand(request.idempotencyKey(), payment.providerReference(),
                Money.normalize(request.amount()), request.reason());
    }

    public Refund toNewRefund(String refundId, Payment payment, RefundPaymentRequest request,
                              String providerReference, Instant now) {
        return new Refund(refundId, payment.id(), Money.normalize(request.amount()), request.reason(),
                request.idempotencyKey(), providerReference, now);
    }

    private PaymentResponse toResponse(Payment payment, String userId, List<Refund> refunds) {
        return new PaymentResponse(payment.id(), payment.orderId(), userId, payment.amount(), payment.currency(),
                payment.method(), payment.status(), payment.failureCode(), payment.failureReason(),
                payment.providerReference(), payment.cardBrand(), payment.cardLast4(), payment.upiIdMasked(),
                payment.refundedAmount(), payment.refundedAt(), toRefundResponses(refunds), payment.createdAt(),
                payment.updatedAt());
    }

    private List<RefundResponse> toRefundResponses(List<Refund> refunds) {
        return refunds.stream().sorted(OLDEST_FIRST).map(this::toRefundResponse).toList();
    }
}
