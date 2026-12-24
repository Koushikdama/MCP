package com.shopmcp.order.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shopmcp.order.client.InventoryClient;
import com.shopmcp.order.client.ProductClient;
import com.shopmcp.order.client.UserClient;
import com.shopmcp.order.client.VendorClient;
import com.shopmcp.order.client.dto.VendorSummaryDto;
import com.shopmcp.order.dto.response.ProductCountsResponse;
import com.shopmcp.order.dto.response.StockCountsResponse;
import com.shopmcp.order.dto.response.UserCountsResponse;
import com.shopmcp.order.dto.response.VendorCountsResponse;
import com.shopmcp.order.entity.FulfilmentStatus;
import com.shopmcp.order.entity.OrderStatus;
import com.shopmcp.order.exception.DownstreamTimeoutException;
import com.shopmcp.order.exception.ValidationException;
import com.shopmcp.order.repository.FulfilmentRepository;
import com.shopmcp.order.repository.OrderRepository;
import com.shopmcp.order.repository.SalesTotals;
import com.shopmcp.order.security.CurrentUser;
import com.shopmcp.order.support.TestData;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

class DashboardServiceTest {

    private final StoreContextService storeContextService = mock(StoreContextService.class);
    private final OrderRepository orderRepository = mock(OrderRepository.class);
    private final FulfilmentRepository fulfilmentRepository = mock(FulfilmentRepository.class);
    private final UserClient userClient = mock(UserClient.class);
    private final VendorClient vendorClient = mock(VendorClient.class);
    private final ProductClient productClient = mock(ProductClient.class);
    private final InventoryClient inventoryClient = mock(InventoryClient.class);
    private final DashboardService service = new DashboardService(storeContextService, orderRepository,
            fulfilmentRepository, userClient, vendorClient, productClient, inventoryClient, TestData.CLOCK);

    @BeforeEach
    void setUp() {
        when(productClient.counts(any())).thenReturn(Mono.just(new ProductCountsResponse(3, 2, 1)));
        when(inventoryClient.counts(any())).thenReturn(Mono.just(new StockCountsResponse(3, 1, 0)));
        when(userClient.counts(any(), any())).thenReturn(Mono.just(new UserCountsResponse(2, 2, 0, 2)));
        when(vendorClient.counts(any(), any())).thenReturn(Mono.just(new VendorCountsResponse(1, 0, 1, 0, 0, 1)));
        when(orderRepository.countMatching(any())).thenReturn(Mono.just(1L));
        when(fulfilmentRepository.countMatching(any())).thenReturn(Mono.just(4L));
        when(fulfilmentRepository.totals(any())).thenReturn(Mono.just(new SalesTotals(1, 2, new BigDecimal("10.50"))));
    }

    @Test
    void storeSalesLeaveOutCancelledLinesAndDefaultToThirtyDays() {
        givenStore();

        StepVerifier.create(service.store(user(), null, null))
                .assertNext(dashboard -> {
                    assertThat(dashboard.store().storeName()).isEqualTo("Acme Audio");
                    assertThat(dashboard.period().to()).isEqualTo(TestData.CLOCK.instant());
                    assertThat(dashboard.period().from())
                            .isEqualTo(TestData.CLOCK.instant().minus(Duration.ofDays(30)));
                    assertThat(dashboard.sales().orderLines()).isEqualTo(3);
                    assertThat(dashboard.sales().unitsSold()).isEqualTo(6);
                    assertThat(dashboard.sales().revenue()).isEqualByComparingTo("31.50");
                    assertThat(dashboard.sales().byStatus()).hasSize(FulfilmentStatus.values().length);
                    assertThat(dashboard.waitingToShip()).isEqualTo(4);
                    assertThat(dashboard.unavailableSections()).isEmpty();
                })
                .verifyComplete();
        verify(productClient).counts(TestData.VENDOR_A);
        verify(fulfilmentRepository, never()).totals(argThat(criteria -> criteria.vendorId() == null));
    }

    @Test
    void storeDashboardStillLoadsWhenStockIsUnavailable() {
        givenStore();
        when(inventoryClient.counts(any()))
                .thenReturn(Mono.error(new DownstreamTimeoutException("inventory-service", null)));

        StepVerifier.create(service.store(user(), null, null))
                .assertNext(dashboard -> {
                    assertThat(dashboard.stock()).isNull();
                    assertThat(dashboard.products().total()).isEqualTo(3);
                    assertThat(dashboard.unavailableSections()).containsExactly("stock");
                })
                .verifyComplete();
    }

    @Test
    void platformDashboardShowsEverySectionToAnAdministrator() {
        StepVerifier.create(service.platform(user("users:read", "vendors:read", "products:read", "inventory:read",
                        "orders:read"), null, null))
                .assertNext(dashboard -> {
                    assertThat(dashboard.users().total()).isEqualTo(2);
                    assertThat(dashboard.vendors().approved()).isEqualTo(1);
                    assertThat(dashboard.orders()).containsOnlyKeys(OrderStatus.values());
                    assertThat(dashboard.sales().revenue()).isEqualByComparingTo("31.50");
                })
                .verifyComplete();
    }

    @Test
    void platformDashboardHidesSectionsWithoutPermission() {
        StepVerifier.create(service.platform(user("products:read"), null, null))
                .assertNext(dashboard -> {
                    assertThat(dashboard.products()).isNotNull();
                    assertThat(dashboard.users()).isNull();
                    assertThat(dashboard.orders()).isNull();
                    assertThat(dashboard.sales()).isNull();
                    assertThat(dashboard.unavailableSections()).isEmpty();
                })
                .verifyComplete();
        verify(orderRepository, never()).countMatching(any());
    }

    @Test
    void periodMustRunForward() {
        StepVerifier.create(service.platform(user("orders:read"), TestData.NOW, TestData.NOW))
                .expectError(ValidationException.class)
                .verify();
    }

    private void givenStore() {
        when(storeContextService.requireOwnStore(TestData.VENDOR_A_USER)).thenReturn(Mono.just(
                new VendorSummaryDto(TestData.VENDOR_A, TestData.VENDOR_A_USER, "Acme Audio", "APPROVED")));
    }

    private static CurrentUser user(String... permissions) {
        return new CurrentUser(TestData.VENDOR_A_USER, "owner@example.com", "Owner", Set.of("USER"),
                Set.of(permissions));
    }
}
