package com.shopmcp.payment.config;

import com.shopmcp.payment.entity.CardBrand;
import com.shopmcp.payment.entity.Payment;
import com.shopmcp.payment.entity.PaymentFailureCode;
import com.shopmcp.payment.entity.PaymentMethod;
import com.shopmcp.payment.entity.PaymentStatus;
import com.shopmcp.payment.entity.Refund;
import com.shopmcp.payment.repository.PaymentRepository;
import com.shopmcp.payment.repository.RefundRepository;
import com.shopmcp.payment.util.Money;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;

@Component
@Profile(LocalSeedData.LOCAL_PROFILE)
public class LocalSeedData implements ApplicationRunner {

    static final String LOCAL_PROFILE = "local";
    private static final Logger log = LoggerFactory.getLogger(LocalSeedData.class);
    private static final String ASHA = "3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22";
    private static final String VIKRAM = "8d4e2f1a-6b3c-4d5e-a7f8-9b0c1d2e3f4a";
    private static final String REFUNDED_PAYMENT_ID = "5f6e7d8c-1b2a-4c3d-9e8f-7a6b5c4d3e2f";
    private static final String REFUNDED_ORDER_ID = "e3a9c1d7-5b2f-4a6e-8c0d-2f4b6d8e0a1c";
    private static final BigDecimal ZERO = new BigDecimal("0.00");
    private static final BigDecimal REFUNDED_AMOUNT = new BigDecimal("4999.00");
    private static final Instant REFUNDED_AT = Instant.parse("2026-10-12T15:30:00Z");
    private static final long INITIAL_VERSION = 0L;
    private static final long REFUNDED_VERSION = 1L;

    private final PaymentRepository paymentRepository;
    private final RefundRepository refundRepository;

    public LocalSeedData(PaymentRepository paymentRepository, RefundRepository refundRepository) {
        this.paymentRepository = paymentRepository;
        this.refundRepository = refundRepository;
    }

    @Override
    public void run(ApplicationArguments args) {
        Flux.fromIterable(payments())
                .concatMap(paymentRepository::insertIfAbsent)
                .thenMany(Flux.fromIterable(refunds()).concatMap(refundRepository::insertIfAbsent))
                .then()
                .subscribe(ignored -> { },
                        error -> log.atError().setMessage("Local seed data failed").setCause(error).log(),
                        () -> log.info("Local seed data ready"));
    }

    private static List<Payment> payments() {
        Instant succeededAt = Instant.parse("2026-10-14T10:16:02Z");
        Instant failedAt = Instant.parse("2026-10-13T18:42:10Z");
        Instant refundedCreatedAt = Instant.parse("2026-10-12T09:05:44Z");
        return List.of(
                new Payment("4a3b2c1d-9e8f-4a7b-8c6d-5e4f3a2b1c0d", "7c9e6679-7425-40de-944b-e07fc1f90ae7", ASHA,
                        new BigDecimal("2647.00"), Money.CURRENCY, PaymentMethod.CARD, PaymentStatus.SUCCEEDED, null,
                        null, "MOCK-8F3K2L", CardBrand.VISA, "4242", null,
                        "pay:7c9e6679-7425-40de-944b-e07fc1f90ae7:2d9f6b3a-4c5e-4f70-8b1c-8d9e0f1a2b3c", ZERO, null,
                        succeededAt, succeededAt, INITIAL_VERSION),
                new Payment("c2d3e4f5-6a7b-4c8d-9e0f-1a2b3c4d5e6f", "b1f4e7a2-3c5d-4e8f-9a0b-1c2d3e4f5a6b", ASHA,
                        new BigDecimal("1299.00"), Money.CURRENCY, PaymentMethod.UPI, PaymentStatus.FAILED,
                        PaymentFailureCode.UPI_DECLINED, PaymentFailureCode.UPI_DECLINED.defaultReason(),
                        "MOCK-7QH2ZD", null, null, "fa****@upi",
                        "pay:b1f4e7a2-3c5d-4e8f-9a0b-1c2d3e4f5a6b:5e6f7a8b-9c0d-4e1f-8a2b-3c4d5e6f7a8b", ZERO, null,
                        failedAt, failedAt, INITIAL_VERSION),
                new Payment(REFUNDED_PAYMENT_ID, REFUNDED_ORDER_ID, VIKRAM, REFUNDED_AMOUNT, Money.CURRENCY,
                        PaymentMethod.CARD, PaymentStatus.REFUNDED, null, null, "MOCK-3RW8KC", CardBrand.MASTERCARD,
                        "4444", null, "pay:" + REFUNDED_ORDER_ID + ":0a1b2c3d-4e5f-4a6b-9c7d-8e9f0a1b2c3d",
                        REFUNDED_AMOUNT, REFUNDED_AT, refundedCreatedAt, REFUNDED_AT, REFUNDED_VERSION));
    }

    private static List<Refund> refunds() {
        return List.of(new Refund("9e8d7c6b-5a4f-4e3d-8c2b-1a0f9e8d7c6b", REFUNDED_PAYMENT_ID, REFUNDED_AMOUNT,
                "Order cancelled by customer (USER_REQUESTED)", "refund:" + REFUNDED_ORDER_ID, "MOCKRF-4N9TXB",
                REFUNDED_AT));
    }
}
