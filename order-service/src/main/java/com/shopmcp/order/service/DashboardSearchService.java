package com.shopmcp.order.service;

import com.shopmcp.order.client.UserClient;
import com.shopmcp.order.client.VendorClient;
import com.shopmcp.order.client.dto.UserSearchDto;
import com.shopmcp.order.client.dto.VendorSearchDto;
import com.shopmcp.order.dto.request.DashboardSearchRequest;
import com.shopmcp.order.dto.response.PageResponse;
import com.shopmcp.order.entity.OrderStatus;
import com.shopmcp.order.exception.ErrorCode;
import com.shopmcp.order.exception.ShopException;
import com.shopmcp.order.exception.ValidationException;
import com.shopmcp.order.security.CurrentUser;
import com.shopmcp.order.security.Permission;
import com.shopmcp.order.web.PageQuery;
import com.shopmcp.order.web.SortQuery;
import java.util.Arrays;
import java.util.List;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

@Service
public class DashboardSearchService {

    private static final List<String> USER_STATUSES = List.of("ACTIVE", "DISABLED");
    private static final List<String> VENDOR_STATUSES = List.of("PENDING", "APPROVED", "REJECTED", "SUSPENDED");
    private static final List<String> ORDER_STATUSES = Arrays.stream(OrderStatus.values()).map(Enum::name).toList();
    private static final String STATUS = "status";
    private static final String TO = "to";

    private final OrderQueryService orderQueryService;
    private final UserClient userClient;
    private final VendorClient vendorClient;

    public DashboardSearchService(OrderQueryService orderQueryService, UserClient userClient,
                                  VendorClient vendorClient) {
        this.orderQueryService = orderQueryService;
        this.userClient = userClient;
        this.vendorClient = vendorClient;
    }

    public Mono<PageResponse<Object>> search(CurrentUser user, DashboardSearchRequest request) {
        return Mono.defer(() -> {
            PageQuery page = PageQuery.of(request.page(), request.size());
            requireOrdered(request);
            return switch (request.type()) {
                case ORDERS -> orders(user, request, page);
                case USERS -> users(user, request, page);
                case VENDORS -> vendors(user, request, page);
            };
        });
    }

    private Mono<PageResponse<Object>> orders(CurrentUser user, DashboardSearchRequest request, PageQuery page) {
        requirePermission(user, Permission.ORDERS_READ);
        rejectIfPresent("q", request.q(), request);
        rejectIfPresent("role", request.role(), request);
        requireStatus(request.status(), ORDER_STATUSES);
        OrderStatus status = request.status() == null ? null : OrderStatus.valueOf(request.status());
        SortQuery sort = SortQuery.parse(request.sort(), OrderQueryService.SORT_FIELDS,
                OrderQueryService.DEFAULT_SORT);
        return orderQueryService.search(new OrderFilter(status, request.userId(), request.vendorId(),
                request.from(), request.to()), page, sort).map(DashboardSearchService::untyped);
    }

    private Mono<PageResponse<Object>> users(CurrentUser user, DashboardSearchRequest request, PageQuery page) {
        requirePermission(user, Permission.USERS_READ);
        rejectIfPresent("userId", request.userId(), request);
        rejectIfPresent("vendorId", request.vendorId(), request);
        requireStatus(request.status(), USER_STATUSES);
        return userClient.search(new UserSearchDto(request.q(), request.role(), request.status(), request.from(),
                request.to(), page.page(), page.size(), request.sort())).map(DashboardSearchService::untyped);
    }

    private Mono<PageResponse<Object>> vendors(CurrentUser user, DashboardSearchRequest request, PageQuery page) {
        requirePermission(user, Permission.VENDORS_READ);
        rejectIfPresent("role", request.role(), request);
        rejectIfPresent("userId", request.userId(), request);
        rejectIfPresent("vendorId", request.vendorId(), request);
        requireStatus(request.status(), VENDOR_STATUSES);
        return vendorClient.search(new VendorSearchDto(request.q(), request.status(), request.from(), request.to(),
                page.page(), page.size(), request.sort())).map(DashboardSearchService::untyped);
    }

    private static <T> PageResponse<Object> untyped(PageResponse<T> page) {
        return page.map(item -> (Object) item);
    }

    private static void requirePermission(CurrentUser user, Permission permission) {
        if (!user.hasPermission(permission)) {
            throw new ShopException(ErrorCode.FORBIDDEN, "This search requires the " + permission.value()
                    + " permission.");
        }
    }

    private static void requireStatus(String status, List<String> allowed) {
        if (status != null && !allowed.contains(status)) {
            throw new ValidationException(STATUS, "must be one of " + allowed, status);
        }
    }

    private static void requireOrdered(DashboardSearchRequest request) {
        if (request.from() != null && request.to() != null && !request.from().isBefore(request.to())) {
            throw new ValidationException(TO, "must be after from", request.to());
        }
    }

    private static void rejectIfPresent(String filter, Object value, DashboardSearchRequest request) {
        if (value != null) {
            throw new ValidationException(filter, "cannot be used when type is " + request.type(), value);
        }
    }
}
