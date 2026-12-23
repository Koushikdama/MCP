package com.shopmcp.payment.service;

import com.shopmcp.payment.dto.request.PaymentSearchRequest;
import com.shopmcp.payment.dto.response.PageResponse;
import com.shopmcp.payment.dto.response.PaymentResponse;
import com.shopmcp.payment.entity.Payment;
import com.shopmcp.payment.entity.Refund;
import com.shopmcp.payment.exception.PaymentNotFoundException;
import com.shopmcp.payment.mapper.PaymentMapper;
import com.shopmcp.payment.repository.PaymentQueryRepository;
import com.shopmcp.payment.repository.PaymentRepository;
import com.shopmcp.payment.repository.PaymentSearchCriteria;
import com.shopmcp.payment.repository.RefundRepository;
import com.shopmcp.payment.web.PageQuery;
import com.shopmcp.payment.web.SortQuery;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;
import reactor.util.function.Tuple2;
import reactor.util.function.Tuples;

@Service
public class PaymentQueryService {

    private static final Set<String> SORT_FIELDS =
            Set.of(PaymentQueryRepository.SORT_CREATED_AT, PaymentQueryRepository.SORT_AMOUNT);
    private static final SortQuery DEFAULT_SORT = new SortQuery(PaymentQueryRepository.SORT_CREATED_AT, true);

    private final PaymentRepository paymentRepository;
    private final RefundRepository refundRepository;
    private final PaymentQueryRepository queryRepository;
    private final PaymentMapper mapper;

    public PaymentQueryService(PaymentRepository paymentRepository, RefundRepository refundRepository,
                               PaymentQueryRepository queryRepository, PaymentMapper mapper) {
        this.paymentRepository = paymentRepository;
        this.refundRepository = refundRepository;
        this.queryRepository = queryRepository;
        this.mapper = mapper;
    }

    public Mono<PageResponse<PaymentResponse>> findOwnByOrder(String userId, String orderId, PageQuery pageQuery) {
        return paymentRepository.findByOrderIdAndUserIdOrderByCreatedAtDesc(orderId, userId)
                .collectList()
                .flatMap(payments -> {
                    List<Payment> page = pageOf(payments, pageQuery);
                    return refundsByPayment(page)
                            .map(refunds -> PageResponse.of(page.stream()
                                    .map(payment -> mapper.toOwnResponse(payment, refundsOf(refunds, payment)))
                                    .toList(), pageQuery, payments.size()));
                });
    }

    public Mono<PaymentResponse> findOwnById(String userId, String paymentId) {
        return withRefunds(paymentRepository.findByIdAndUserId(paymentId, userId), paymentId)
                .map(found -> mapper.toOwnResponse(found.getT1(), found.getT2()));
    }

    public Mono<PaymentResponse> findById(String paymentId) {
        return withRefunds(paymentRepository.findById(paymentId), paymentId)
                .map(found -> mapper.toResponse(found.getT1(), found.getT2()));
    }

    public Mono<PageResponse<PaymentResponse>> search(PaymentSearchRequest request) {
        return Mono.defer(() -> {
            PageQuery pageQuery = PageQuery.of(request.page(), request.size());
            SortQuery sort = SortQuery.parse(request.sort(), SORT_FIELDS, DEFAULT_SORT);
            PaymentSearchCriteria criteria = new PaymentSearchCriteria(request.status(), request.orderId(),
                    request.userId(), request.from(), request.to());
            return Mono.zip(queryRepository.search(criteria, sort, pageQuery).collectList(),
                            queryRepository.count(criteria))
                    .flatMap(pageAndTotal -> refundsByPayment(pageAndTotal.getT1())
                            .map(refunds -> PageResponse.of(pageAndTotal.getT1().stream()
                                    .map(payment -> mapper.toResponse(payment, refundsOf(refunds, payment)))
                                    .toList(), pageQuery, pageAndTotal.getT2())));
        });
    }

    private Mono<Tuple2<Payment, List<Refund>>> withRefunds(Mono<Payment> payment, String paymentId) {
        return payment
                .switchIfEmpty(Mono.error(() -> new PaymentNotFoundException(paymentId)))
                .flatMap(found -> refundRepository.findByPaymentIdOrderByCreatedAtAsc(found.id())
                        .collectList()
                        .map(refunds -> Tuples.of(found, refunds)));
    }

    private static List<Payment> pageOf(List<Payment> payments, PageQuery pageQuery) {
        int from = (int) Math.min((long) pageQuery.page() * pageQuery.size(), payments.size());
        int to = Math.min(from + pageQuery.size(), payments.size());
        return payments.subList(from, to);
    }

    private Mono<Map<String, List<Refund>>> refundsByPayment(List<Payment> payments) {
        if (payments.isEmpty()) {
            return Mono.just(Map.of());
        }
        List<String> ids = payments.stream().map(Payment::id).toList();
        return refundRepository.findByPaymentIdIn(ids).collect(Collectors.groupingBy(Refund::paymentId));
    }

    private static List<Refund> refundsOf(Map<String, List<Refund>> refunds, Payment payment) {
        return refunds.getOrDefault(payment.id(), List.of());
    }
}
