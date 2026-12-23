package com.shopmcp.payment.service;

import com.shopmcp.payment.client.PaymentProvider;
import com.shopmcp.payment.dto.request.RefundPaymentRequest;
import com.shopmcp.payment.dto.response.PaymentDto;
import com.shopmcp.payment.entity.Payment;
import com.shopmcp.payment.entity.PaymentStatus;
import com.shopmcp.payment.entity.Refund;
import com.shopmcp.payment.exception.IdempotencyKeyReusedException;
import com.shopmcp.payment.exception.PaymentNotFoundException;
import com.shopmcp.payment.exception.RefundNotAllowedException;
import com.shopmcp.payment.mapper.PaymentMapper;
import com.shopmcp.payment.repository.PaymentRepository;
import com.shopmcp.payment.repository.RefundRepository;
import com.shopmcp.payment.repository.RefundWriteResult;
import com.shopmcp.payment.util.Ids;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

@Service
public class RefundService {

    private static final Logger log = LoggerFactory.getLogger(RefundService.class);

    private final PaymentRepository paymentRepository;
    private final RefundRepository refundRepository;
    private final PaymentProvider provider;
    private final PaymentMapper mapper;
    private final PaymentMetrics metrics;
    private final Clock clock;

    public RefundService(PaymentRepository paymentRepository, RefundRepository refundRepository,
                         PaymentProvider provider, PaymentMapper mapper, PaymentMetrics metrics, Clock clock) {
        this.paymentRepository = paymentRepository;
        this.refundRepository = refundRepository;
        this.provider = provider;
        this.mapper = mapper;
        this.metrics = metrics;
        this.clock = clock;
    }

    public Mono<PaymentDto> refund(String paymentId, RefundPaymentRequest request) {
        return refundRepository.findByIdempotencyKey(request.idempotencyKey())
                .flatMap(existing -> replayRefund(existing.paymentId(), paymentId))
                .switchIfEmpty(Mono.defer(() -> newRefund(paymentId, request)));
    }

    private Mono<PaymentDto> newRefund(String paymentId, RefundPaymentRequest request) {
        return paymentRepository.findById(paymentId)
                .switchIfEmpty(Mono.error(() -> new PaymentNotFoundException(paymentId)))
                .flatMap(payment -> rejection(payment, request.amount())
                        .<Mono<PaymentDto>>map(this::rejected)
                        .orElseGet(() -> Detached.run(refundAndRecord(payment, request))));
    }

    private Mono<PaymentDto> refundAndRecord(Payment payment, RefundPaymentRequest request) {
        return provider.refund(mapper.toRefundCommand(payment, request))
                .map(result -> mapper.toNewRefund(Ids.newId(), payment, request, result.providerReference(), now()))
                .flatMap(refund -> refundRepository.recordRefund(refund)
                        .switchIfEmpty(Mono.error(() -> new PaymentNotFoundException(payment.id())))
                        .flatMap(written -> resolve(written, refund)));
    }

    private Mono<PaymentDto> resolve(RefundWriteResult written, Refund refund) {
        return switch (written) {
            case RefundWriteResult.Recorded recorded -> Mono.fromSupplier(() -> completed(recorded.payment(), refund));
            case RefundWriteResult.Replayed replayed -> replayRefund(replayed.paymentId(), refund.paymentId());
            case RefundWriteResult.Rejected rejected -> {
                log.atWarn().setMessage("Refund lost optimistic lock")
                        .addKeyValue("paymentId", rejected.payment().id())
                        .addKeyValue("status", rejected.payment().status())
                        .log();
                yield rejection(rejected.payment(), refund.amount())
                        .<Mono<PaymentDto>>map(Mono::error)
                        .orElseGet(() -> Mono.error(RefundNotAllowedException.alreadyRefunded(rejected.payment())));
            }
        };
    }

    private PaymentDto completed(Payment payment, Refund refund) {
        metrics.refundCompleted();
        log.atInfo().setMessage("Refund completed")
                .addKeyValue("paymentId", payment.id())
                .addKeyValue("orderId", payment.orderId())
                .addKeyValue("userId", payment.userId())
                .addKeyValue("amount", refund.amount())
                .addKeyValue("method", payment.method())
                .addKeyValue("providerReference", refund.providerReference())
                .log();
        return mapper.toDto(payment);
    }

    private Mono<PaymentDto> replayRefund(String refundedPaymentId, String requestedPaymentId) {
        if (!refundedPaymentId.equals(requestedPaymentId)) {
            log.atWarn().setMessage("Idempotency key reused with a different request")
                    .addKeyValue("paymentId", requestedPaymentId)
                    .log();
            return Mono.error(IdempotencyKeyReusedException.forRefund());
        }
        return paymentRepository.findById(requestedPaymentId)
                .switchIfEmpty(Mono.error(() -> new PaymentNotFoundException(requestedPaymentId)))
                .doOnNext(payment -> log.atInfo().setMessage("Refund replayed")
                        .addKeyValue("paymentId", payment.id())
                        .addKeyValue("status", payment.status())
                        .log())
                .map(mapper::toDto);
    }

    private Mono<PaymentDto> rejected(RefundNotAllowedException exception) {
        log.atWarn().setMessage("Refund rejected")
                .addKeyValue("detail", exception.getMessage())
                .log();
        return Mono.error(exception);
    }

    private Optional<RefundNotAllowedException> rejection(Payment payment, BigDecimal amount) {
        if (payment.status() == PaymentStatus.REFUNDED) {
            return Optional.of(RefundNotAllowedException.alreadyRefunded(payment));
        }
        if (!payment.status().canRefund()) {
            return Optional.of(RefundNotAllowedException.notSucceeded(payment));
        }
        if (payment.refundableAmount().compareTo(amount) != 0) {
            return Optional.of(RefundNotAllowedException.amountMismatch(payment, amount));
        }
        return Optional.empty();
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
