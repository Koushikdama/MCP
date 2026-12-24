package com.shopmcp.order.service;

import com.shopmcp.order.client.InventoryClient;
import com.shopmcp.order.client.ProductClient;
import com.shopmcp.order.client.UserClient;
import com.shopmcp.order.client.VendorClient;
import com.shopmcp.order.client.dto.VendorSummaryDto;
import com.shopmcp.order.dto.response.PlatformDashboardResponse;
import com.shopmcp.order.dto.response.SalesResponse;
import com.shopmcp.order.dto.response.StatusSalesResponse;
import com.shopmcp.order.dto.response.StoreDashboardResponse;
import com.shopmcp.order.dto.response.StoreRefResponse;
import com.shopmcp.order.entity.FulfilmentStatus;
import com.shopmcp.order.entity.OrderStatus;
import com.shopmcp.order.repository.FulfilmentRepository;
import com.shopmcp.order.repository.FulfilmentSearchCriteria;
import com.shopmcp.order.repository.OrderRepository;
import com.shopmcp.order.repository.OrderSearchCriteria;
import com.shopmcp.order.security.CurrentUser;
import com.shopmcp.order.security.Permission;
import com.shopmcp.order.util.Money;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Service
public class DashboardService {

    private static final String USERS = "users";
    private static final String VENDORS = "vendors";
    private static final String PRODUCTS = "products";
    private static final String STOCK = "stock";

    private final StoreContextService storeContextService;
    private final OrderRepository orderRepository;
    private final FulfilmentRepository fulfilmentRepository;
    private final UserClient userClient;
    private final VendorClient vendorClient;
    private final ProductClient productClient;
    private final InventoryClient inventoryClient;
    private final Clock clock;

    public DashboardService(StoreContextService storeContextService, OrderRepository orderRepository,
                            FulfilmentRepository fulfilmentRepository, UserClient userClient,
                            VendorClient vendorClient, ProductClient productClient, InventoryClient inventoryClient,
                            Clock clock) {
        this.storeContextService = storeContextService;
        this.orderRepository = orderRepository;
        this.fulfilmentRepository = fulfilmentRepository;
        this.userClient = userClient;
        this.vendorClient = vendorClient;
        this.productClient = productClient;
        this.inventoryClient = inventoryClient;
        this.clock = clock;
    }

    public Mono<StoreDashboardResponse> store(CurrentUser user, Instant from, Instant to) {
        return Mono.defer(() -> {
            DashboardPeriod period = DashboardPeriod.of(from, to, clock.instant());
            return storeContextService.requireOwnStore(user.userId()).flatMap(store -> store(store, period));
        });
    }

    public Mono<PlatformDashboardResponse> platform(CurrentUser user, Instant from, Instant to) {
        return Mono.defer(() -> {
            DashboardPeriod period = DashboardPeriod.of(from, to, clock.instant());
            boolean ordersVisible = user.hasPermission(Permission.ORDERS_READ);
            return Mono.zip(
                            DashboardSection.loadIf(user.hasPermission(Permission.USERS_READ), USERS,
                                    userClient.counts(period.from(), period.to())),
                            DashboardSection.loadIf(user.hasPermission(Permission.VENDORS_READ), VENDORS,
                                    vendorClient.counts(period.from(), period.to())),
                            DashboardSection.loadIf(user.hasPermission(Permission.PRODUCTS_READ), PRODUCTS,
                                    productClient.counts(null)),
                            DashboardSection.loadIf(user.hasPermission(Permission.INVENTORY_READ), STOCK,
                                    inventoryClient.counts(null)),
                            ordersVisible ? orders(period) : Mono.just(Map.<OrderStatus, Long>of()),
                            ordersVisible ? sales(null, period) : Mono.just(emptySales()))
                    .map(parts -> new PlatformDashboardResponse(period.toResponse(), parts.getT1().value(),
                            parts.getT2().value(), parts.getT3().value(), parts.getT4().value(),
                            ordersVisible ? parts.getT5() : null, ordersVisible ? parts.getT6() : null,
                            DashboardSection.namesOfUnavailable(parts.getT1(), parts.getT2(), parts.getT3(),
                                    parts.getT4())));
        });
    }

    private Mono<StoreDashboardResponse> store(VendorSummaryDto store, DashboardPeriod period) {
        return Mono.zip(DashboardSection.load(PRODUCTS, productClient.counts(store.id())),
                        DashboardSection.load(STOCK, inventoryClient.counts(store.id())),
                        sales(store.id(), period),
                        fulfilmentRepository.countMatching(new FulfilmentSearchCriteria(store.id(), null,
                                FulfilmentStatus.PENDING, null, null)))
                .map(parts -> new StoreDashboardResponse(
                        new StoreRefResponse(store.id(), store.storeName(), store.status()), period.toResponse(),
                        parts.getT1().value(), parts.getT2().value(), parts.getT3(), parts.getT4(),
                        DashboardSection.namesOfUnavailable(parts.getT1(), parts.getT2())));
    }

    private Mono<Map<OrderStatus, Long>> orders(DashboardPeriod period) {
        return Flux.fromArray(OrderStatus.values())
                .flatMap(status -> orderRepository.countMatching(new OrderSearchCriteria(status, null, null,
                                period.from(), period.to()))
                        .map(count -> Map.entry(status, count)))
                .collectMap(Map.Entry::getKey, Map.Entry::getValue, TreeMap::new);
    }

    private Mono<SalesResponse> sales(String vendorId, DashboardPeriod period) {
        return Flux.fromArray(FulfilmentStatus.values())
                .flatMapSequential(status -> fulfilmentRepository.totals(new FulfilmentSearchCriteria(vendorId, null,
                                status, period.from(), period.to()))
                        .map(totals -> new StatusSalesResponse(status, totals.orderLines(), totals.units(),
                                totals.amount())))
                .collectList()
                .map(DashboardService::toSales);
    }

    private static SalesResponse toSales(List<StatusSalesResponse> byStatus) {
        List<StatusSalesResponse> sold = byStatus.stream()
                .filter(sales -> sales.status() != FulfilmentStatus.CANCELLED
                        && sales.status() != FulfilmentStatus.RETURNED)
                .toList();
        return new SalesResponse(Money.CURRENCY,
                sold.stream().mapToLong(StatusSalesResponse::orderLines).sum(),
                sold.stream().mapToLong(StatusSalesResponse::units).sum(),
                Money.normalize(sold.stream().map(StatusSalesResponse::amount)
                        .reduce(BigDecimal.ZERO, BigDecimal::add)),
                byStatus);
    }

    private static SalesResponse emptySales() {
        return toSales(List.of());
    }
}
