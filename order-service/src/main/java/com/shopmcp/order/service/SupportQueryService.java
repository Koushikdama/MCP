package com.shopmcp.order.service;

import com.shopmcp.order.dto.request.CreateSupportQueryRequest;
import com.shopmcp.order.dto.response.PageResponse;
import com.shopmcp.order.dto.response.SupportQueryResponse;
import com.shopmcp.order.entity.SupportAuthor;
import com.shopmcp.order.entity.SupportMessage;
import com.shopmcp.order.entity.SupportQuery;
import com.shopmcp.order.entity.SupportQueryStatus;
import com.shopmcp.order.entity.SupportQueryType;
import com.shopmcp.order.exception.OrderNotFoundException;
import com.shopmcp.order.exception.SupportQueryClosedException;
import com.shopmcp.order.exception.SupportQueryFullException;
import com.shopmcp.order.exception.SupportQueryNotFoundException;
import com.shopmcp.order.exception.ValidationException;
import com.shopmcp.order.mapper.SupportQueryMapper;
import com.shopmcp.order.repository.OrderRepository;
import com.shopmcp.order.repository.SupportQueryRepository;
import com.shopmcp.order.repository.SupportSearchCriteria;
import com.shopmcp.order.security.CurrentUser;
import com.shopmcp.order.security.Permission;
import com.shopmcp.order.util.Ids;
import com.shopmcp.order.web.PageQuery;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

@Service
public class SupportQueryService {

    static final int MAX_MESSAGES = 100;

    private final SupportQueryRepository repository;
    private final OrderRepository orderRepository;
    private final SupportNotifier notifier;
    private final SupportQueryMapper mapper;
    private final Clock clock;

    public SupportQueryService(SupportQueryRepository repository, OrderRepository orderRepository,
                               SupportNotifier notifier, SupportQueryMapper mapper, Clock clock) {
        this.repository = repository;
        this.orderRepository = orderRepository;
        this.notifier = notifier;
        this.mapper = mapper;
        this.clock = clock;
    }

    public Mono<SupportQueryResponse> open(CurrentUser customer, CreateSupportQueryRequest request) {
        return orderNumber(customer, request.orderId())
                .map(orderNumber -> toQuery(customer, request, orderNumber.orElse(null)))
                .flatMap(repository::insert)
                .doOnNext(notifier::customerWrote)
                .map(mapper::toResponse);
    }

    public Mono<PageResponse<SupportQueryResponse>> list(CurrentUser caller, String userId, SupportQueryType type,
                                                         SupportQueryStatus status, PageQuery page) {
        boolean staff = isStaff(caller);
        if (!staff && userId != null) {
            return Mono.error(new ValidationException("userId", "filter requires the "
                    + Permission.SUPPORT_MANAGE.value() + " permission", userId));
        }
        SupportSearchCriteria criteria = new SupportSearchCriteria(staff ? userId : caller.userId(), type, status);
        return Mono.zip(repository.search(criteria, page)
                                .map(staff ? mapper::toFullSummary : mapper::toSummary).collectList(),
                        repository.count(criteria))
                .map(parts -> PageResponse.of(parts.getT1(), page, parts.getT2()));
    }

    public Mono<SupportQueryResponse> get(CurrentUser caller, String queryId) {
        return repository.findById(queryId)
                .filter(query -> isStaff(caller) || query.belongsTo(caller.userId()))
                .switchIfEmpty(Mono.error(() -> new SupportQueryNotFoundException(queryId)))
                .map(query -> view(caller, query));
    }

    public Mono<SupportQueryResponse> reply(CurrentUser caller, String queryId, String text) {
        return repository.update(queryId, query -> {
                    requireAccess(caller, query);
                    requireOpen(query);
                    if (query.messages().size() >= MAX_MESSAGES) {
                        throw new SupportQueryFullException(MAX_MESSAGES);
                    }
                    return query.withMessage(message(author(caller, query), caller.userId(), text));
                })
                .doOnNext(query -> {
                    if (query.belongsTo(caller.userId())) {
                        notifier.customerWrote(query);
                    } else {
                        notifier.staffReplied(query);
                    }
                })
                .map(query -> view(caller, query));
    }

    public Mono<SupportQueryResponse> close(CurrentUser staff, String queryId) {
        return repository.update(queryId, query -> {
                    requireOpen(query);
                    return query.closed(staff.userId(), clock.instant());
                })
                .doOnNext(notifier::closed)
                .map(mapper::toFullResponse);
    }

    private Mono<Optional<String>> orderNumber(CurrentUser customer, String orderId) {
        if (orderId == null) {
            return Mono.just(Optional.empty());
        }
        return orderRepository.findById(orderId)
                .filter(order -> order.getUserId().equals(customer.userId()))
                .switchIfEmpty(Mono.error(() -> new OrderNotFoundException(orderId)))
                .map(order -> Optional.of(order.getOrderNumber()));
    }

    private SupportQuery toQuery(CurrentUser customer, CreateSupportQueryRequest request, String orderNumber) {
        SupportMessage first = message(SupportAuthor.CUSTOMER, customer.userId(), request.message());
        return new SupportQuery(Ids.newId(), customer.userId(), customer.name(), customer.email(), request.type(),
                request.subject().trim(), SupportQueryStatus.OPEN, request.orderId(), orderNumber, List.of(first),
                null, null, first.createdAt(), first.createdAt());
    }

    private SupportMessage message(SupportAuthor author, String authorId, String text) {
        return new SupportMessage(Ids.newId(), author, authorId, text.trim(), clock.instant());
    }

    private SupportQueryResponse view(CurrentUser caller, SupportQuery query) {
        return isStaff(caller) ? mapper.toFullResponse(query) : mapper.toResponse(query);
    }

    private static SupportAuthor author(CurrentUser caller, SupportQuery query) {
        return query.belongsTo(caller.userId()) ? SupportAuthor.CUSTOMER : SupportAuthor.STAFF;
    }

    private static void requireAccess(CurrentUser caller, SupportQuery query) {
        if (!isStaff(caller) && !query.belongsTo(caller.userId())) {
            throw new SupportQueryNotFoundException(query.id());
        }
    }

    private static void requireOpen(SupportQuery query) {
        if (query.isClosed()) {
            throw new SupportQueryClosedException();
        }
    }

    private static boolean isStaff(CurrentUser caller) {
        return caller.hasPermission(Permission.SUPPORT_MANAGE);
    }
}
