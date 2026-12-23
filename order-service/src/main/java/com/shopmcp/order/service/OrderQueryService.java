package com.shopmcp.order.service;

import com.shopmcp.order.dto.response.OrderResponse;
import com.shopmcp.order.dto.response.OrderSummaryResponse;
import com.shopmcp.order.dto.response.PageResponse;
import com.shopmcp.order.entity.OrderStatus;
import com.shopmcp.order.exception.OrderNotFoundException;
import com.shopmcp.order.exception.ValidationException;
import com.shopmcp.order.mapper.OrderMapper;
import com.shopmcp.order.repository.OrderRepository;
import com.shopmcp.order.repository.OrderSearchCriteria;
import com.shopmcp.order.repository.OrderSort;
import com.shopmcp.order.repository.OrderSortField;
import com.shopmcp.order.security.CurrentUser;
import com.shopmcp.order.security.Permission;
import com.shopmcp.order.web.PageQuery;
import com.shopmcp.order.web.SortQuery;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

@Service
public class OrderQueryService {

    public static final String SORT_CREATED_AT = "createdAt";
    public static final String SORT_TOTAL_AMOUNT = "totalAmount";
    public static final Set<String> SORT_FIELDS = Set.of(SORT_CREATED_AT, SORT_TOTAL_AMOUNT);
    public static final SortQuery DEFAULT_SORT = new SortQuery(SORT_CREATED_AT, true);
    private static final String USER_ID = "userId";
    private static final String VENDOR_ID = "vendorId";
    private static final String FROM = "from";
    private static final String TO = "to";
    private static final String READ_ALL_REQUIRED = "filter requires the " + Permission.ORDERS_READ.value()
            + " permission";
    private static final Map<String, OrderSortField> SORT_MAPPING = Map.of(SORT_CREATED_AT, OrderSortField.CREATED_AT,
            SORT_TOTAL_AMOUNT, OrderSortField.TOTAL_AMOUNT);

    private final OrderRepository orderRepository;
    private final OrderMapper orderMapper;

    public OrderQueryService(OrderRepository orderRepository, OrderMapper orderMapper) {
        this.orderRepository = orderRepository;
        this.orderMapper = orderMapper;
    }

    public Mono<PageResponse<OrderSummaryResponse>> list(CurrentUser caller, OrderFilter filter, PageQuery page,
                                                         SortQuery sort) {
        if (caller.hasPermission(Permission.ORDERS_READ)) {
            return search(filter, page, sort);
        }
        return Mono.defer(() -> {
            rejectReadAllFilters(filter);
            return listForUser(caller.userId(), filter.status(), page, sort);
        });
    }

    public Mono<OrderResponse> get(CurrentUser caller, String orderId) {
        if (caller.hasPermission(Permission.ORDERS_READ)) {
            return getAny(orderId);
        }
        return getForUser(caller.userId(), orderId);
    }

    public Mono<PageResponse<OrderSummaryResponse>> listForUser(String userId, OrderStatus status, PageQuery page,
                                                               SortQuery sort) {
        return Mono.zip(orderRepository.findByUser(userId, status, toOrderSort(sort), page)
                                .map(orderMapper::toSummary).collectList(),
                        orderRepository.countByUser(userId, status))
                .map(tuple -> PageResponse.of(tuple.getT1(), page, tuple.getT2()));
    }

    public Mono<OrderResponse> getForUser(String userId, String orderId) {
        return orderRepository.findById(orderId)
                .filter(order -> order.getUserId().equals(userId))
                .switchIfEmpty(Mono.error(() -> new OrderNotFoundException(orderId)))
                .map(orderMapper::toResponse);
    }

    public Mono<PageResponse<OrderSummaryResponse>> search(OrderFilter filter, PageQuery page, SortQuery sort) {
        OrderSearchCriteria criteria = new OrderSearchCriteria(filter.status(), filter.userId(), filter.vendorId(),
                filter.from(), filter.to());
        return Mono.zip(orderRepository.search(criteria, toOrderSort(sort), page)
                                .map(orderMapper::toFullSummary).collectList(),
                        orderRepository.countMatching(criteria))
                .map(tuple -> PageResponse.of(tuple.getT1(), page, tuple.getT2()));
    }

    public Mono<OrderResponse> getAny(String orderId) {
        return orderRepository.findById(orderId)
                .switchIfEmpty(Mono.error(() -> new OrderNotFoundException(orderId)))
                .map(orderMapper::toFullResponse);
    }

    private static void rejectReadAllFilters(OrderFilter filter) {
        rejectIfPresent(USER_ID, filter.userId());
        rejectIfPresent(VENDOR_ID, filter.vendorId());
        rejectIfPresent(FROM, filter.from());
        rejectIfPresent(TO, filter.to());
    }

    private static void rejectIfPresent(String parameter, Object value) {
        if (value != null) {
            throw new ValidationException(parameter, READ_ALL_REQUIRED, value);
        }
    }

    private static OrderSort toOrderSort(SortQuery sort) {
        return new OrderSort(SORT_MAPPING.get(sort.field()), sort.descending());
    }
}
