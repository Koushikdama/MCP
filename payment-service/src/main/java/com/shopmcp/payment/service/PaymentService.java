package com.shopmcp.payment.service;

import com.shopmcp.payment.client.PaymentProvider;
import com.shopmcp.payment.dto.request.ChargePaymentRequest;
import com.shopmcp.payment.entity.Payment;
import com.shopmcp.payment.entity.PaymentMethod;
import com.shopmcp.payment.entity.PaymentStatus;
import com.shopmcp.payment.exception.IdempotencyKeyReusedException;
import com.shopmcp.payment.mapper.PaymentMapper;
import com.shopmcp.payment.repository.PaymentInsertResult;
import com.shopmcp.payment.repository.PaymentRepository;
import com.shopmcp.payment.util.Ids;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

@Service
public class PaymentService {

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    private final PaymentDetailsValidator detailsValidator;
    private final UpiMasker upiMasker;
    private final PaymentRepository paymentRepository;
    private final PaymentProvider provider;
    private final PaymentMapper mapper;
    private final PaymentMetrics metrics;
    private final Clock clock;

    public PaymentService(PaymentDetailsValidator detailsValidator, UpiMasker upiMasker,
                          PaymentRepository paymentRepository, PaymentProvider provider, PaymentMapper mapper,
                          PaymentMetrics metrics, Clock clock) {
        this.detailsValidator = detailsValidator;
        this.upiMasker = upiMasker;
        this.paymentRepository = paymentRepository;
        this.provider = provider;
        this.mapper = mapper;
        this.metrics = metrics;
        this.clock = clock;
    }

    public Mono<ChargeOutcome> charge(ChargePaymentRequest request) {
        return Mono.fromRunnable(() -> detailsValidator.validate(request))
                .then(Mono.defer(() -> paymentRepository.findByIdempotencyKey(request.idempotencyKey())))
                .map(existing -> replay(existing, request))
                .switchIfEmpty(Mono.defer(() -> Detached.run(chargeAndInsert(request))));
    }

    private Mono<ChargeOutcome> chargeAndInsert(ChargePaymentRequest request) {
        return provider.charge(mapper.toChargeCommand(request))
                .map(result -> mapper.toNewPayment(Ids.newId(), request, result, maskedUpiId(request), now()))
                .flatMap(paymentRepository::insertIfAbsent)
                .map(inserted -> toOutcome(inserted, request));
    }

    private ChargeOutcome toOutcome(PaymentInsertResult inserted, ChargePaymentRequest request) {
        if (!inserted.created()) {
            return replay(inserted.payment(), request);
        }
        Payment payment = inserted.payment();
        recordNewPayment(payment);
        return new ChargeOutcome(mapper.toDto(payment), true);
    }

    private ChargeOutcome replay(Payment existing, ChargePaymentRequest request) {
        if (!sameFingerprint(existing, request)) {
            log.atWarn().setMessage("Idempotency key reused with a different request")
                    .addKeyValue("paymentId", existing.id())
                    .addKeyValue("orderId", request.orderId())
                    .log();
            throw IdempotencyKeyReusedException.forPayment();
        }
        log.atInfo().setMessage("Payment replayed")
                .addKeyValue("paymentId", existing.id())
                .addKeyValue("orderId", existing.orderId())
                .addKeyValue("userId", existing.userId())
                .addKeyValue("status", existing.status())
                .log();
        return new ChargeOutcome(mapper.toDto(existing), false);
    }

    private boolean sameFingerprint(Payment existing, ChargePaymentRequest request) {
        return existing.orderId().equals(request.orderId())
                && existing.userId().equals(request.userId())
                && existing.amount().compareTo(request.amount()) == 0
                && existing.method() == request.method();
    }

    private void recordNewPayment(Payment payment) {
        if (payment.status() == PaymentStatus.SUCCEEDED) {
            metrics.paymentSucceeded();
            log.atInfo().setMessage("Payment succeeded")
                    .addKeyValue("paymentId", payment.id())
                    .addKeyValue("orderId", payment.orderId())
                    .addKeyValue("userId", payment.userId())
                    .addKeyValue("amount", payment.amount())
                    .addKeyValue("method", payment.method())
                    .addKeyValue("providerReference", payment.providerReference())
                    .log();
            return;
        }
        metrics.paymentFailed(payment.failureCode());
        log.atWarn().setMessage("Payment declined")
                .addKeyValue("paymentId", payment.id())
                .addKeyValue("orderId", payment.orderId())
                .addKeyValue("userId", payment.userId())
                .addKeyValue("amount", payment.amount())
                .addKeyValue("method", payment.method())
                .addKeyValue("failureCode", payment.failureCode())
                .addKeyValue("providerReference", payment.providerReference())
                .log();
    }

    private String maskedUpiId(ChargePaymentRequest request) {
        return request.method() == PaymentMethod.UPI ? upiMasker.mask(request.upiId()) : null;
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
