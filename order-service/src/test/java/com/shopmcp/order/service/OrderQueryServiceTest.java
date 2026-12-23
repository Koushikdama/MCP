package com.shopmcp.order.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shopmcp.order.entity.Order;
import com.shopmcp.order.entity.OrderStatus;
import com.shopmcp.order.exception.OrderNotFoundException;
import com.shopmcp.order.exception.ValidationException;
import com.shopmcp.order.mapper.OrderMapper;
import com.shopmcp.order.repository.OrderSearchCriteria;
import com.shopmcp.order.security.CurrentUser;
import com.shopmcp.order.security.Permission;
import com.shopmcp.order.support.OrderStore;
import com.shopmcp.order.support.TestData;
import com.shopmcp.order.web.PageQuery;
import java.time.Instant;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

class OrderQueryServiceTest {

    private static final PageQuery PAGE = PageQuery.of(0, 20);
    private static final Instant FROM = Instant.parse("2026-10-01T00:00:00Z");
    private static final Instant TO = Instant.parse("2026-10-31T23:59:59Z");

    private final OrderStore store = new OrderStore();
    private OrderQueryService service;

    @BeforeEach
    void setUp() {
        service = new OrderQueryService(store.repository(), new OrderMapper());
    }

    @Test
    void userCannotReadAnotherUsersOrder() {
        Order order = store.save(TestData.pendingOrder(TestData.OTHER_USER_ID));

        StepVerifier.create(service.getForUser(TestData.USER_ID, order.getId()))
                .expectError(OrderNotFoundException.class)
                .verify();
        StepVerifier.create(service.getForUser(TestData.OTHER_USER_ID, order.getId()))
                .assertNext(response -> assertThat(response.id()).isEqualTo(order.getId()))
                .verifyComplete();
    }

    @Test
    void readerGetsAnyOrderWithTheFullView() {
        Order order = store.save(TestData.confirmedOrder(TestData.USER_ID));

        StepVerifier.create(service.get(TestData.staff(Permission.ORDERS_READ.value()), order.getId()))
                .assertNext(response -> {
                    assertThat(response.userId()).isEqualTo(TestData.USER_ID);
                    assertThat(response.reservationId()).isEqualTo(TestData.RESERVATION_ID);
                    assertThat(response.statusHistory()).extracting(entry -> entry.changedBy())
                            .containsOnly(TestData.USER_ID);
                })
                .verifyComplete();
    }

    @Test
    void callerWithoutReadGetsOnlyOwnOrdersWithTheOwnView() {
        Order own = store.save(TestData.confirmedOrder(TestData.USER_ID));
        Order foreign = store.save(TestData.confirmedOrder(TestData.OTHER_USER_ID));
        CurrentUser manager = new CurrentUser(TestData.USER_ID, "asha@example.com", "Asha Rao",
                Set.of("USER", "SUPPORT_AGENT"), Set.of(Permission.ORDERS_MANAGE.value()));

        StepVerifier.create(service.get(manager, foreign.getId()))
                .expectError(OrderNotFoundException.class)
                .verify();
        StepVerifier.create(service.get(TestData.user(TestData.USER_ID), own.getId()))
                .assertNext(response -> {
                    assertThat(response.id()).isEqualTo(own.getId());
                    assertThat(response.userId()).isNull();
                    assertThat(response.reservationId()).isNull();
                    assertThat(response.statusHistory()).extracting(entry -> entry.changedBy()).containsOnlyNulls();
                })
                .verifyComplete();
    }

    @Test
    void readerListsAllOrdersWithEveryFilter() {
        Order order = TestData.confirmedOrder(TestData.OTHER_USER_ID);
        OrderFilter filter = new OrderFilter(OrderStatus.CONFIRMED, TestData.OTHER_USER_ID, TestData.VENDOR_A,
                FROM, TO);
        OrderSearchCriteria criteria = new OrderSearchCriteria(OrderStatus.CONFIRMED, TestData.OTHER_USER_ID,
                TestData.VENDOR_A, FROM, TO);
        when(store.repository().search(eq(criteria), any(), eq(PAGE))).thenReturn(Flux.just(order));
        when(store.repository().countMatching(criteria)).thenReturn(Mono.just(1L));

        StepVerifier.create(service.list(TestData.staff(Permission.ORDERS_READ.value()), filter, PAGE,
                        OrderQueryService.DEFAULT_SORT))
                .assertNext(page -> {
                    assertThat(page.totalElements()).isEqualTo(1);
                    assertThat(page.content()).singleElement().satisfies(summary -> {
                        assertThat(summary.userId()).isEqualTo(TestData.OTHER_USER_ID);
                        assertThat(summary.updatedAt()).isNotNull();
                    });
                })
                .verifyComplete();
        verify(store.repository(), never()).findByUser(anyString(), any(), any(), any());
    }

    @Test
    void callerWithoutReadListsOnlyOwnOrdersWithTheOwnView() {
        Order order = TestData.pendingOrder(TestData.USER_ID);
        when(store.repository().findByUser(eq(TestData.USER_ID), eq(OrderStatus.PENDING_PAYMENT), any(), eq(PAGE)))
                .thenReturn(Flux.just(order));
        when(store.repository().countByUser(TestData.USER_ID, OrderStatus.PENDING_PAYMENT))
                .thenReturn(Mono.just(1L));

        StepVerifier.create(service.list(TestData.user(TestData.USER_ID),
                        OrderFilter.byStatus(OrderStatus.PENDING_PAYMENT), PAGE, OrderQueryService.DEFAULT_SORT))
                .assertNext(page -> assertThat(page.content()).singleElement().satisfies(summary -> {
                    assertThat(summary.id()).isEqualTo(order.getId());
                    assertThat(summary.userId()).isNull();
                    assertThat(summary.updatedAt()).isNull();
                    assertThat(summary.firstItemName()).isNotNull();
                }))
                .verifyComplete();
        verify(store.repository(), never()).search(any(), any(), any());
    }

    @Test
    void callerWithoutReadCannotUseReadAllFilters() {
        OrderFilter filter = new OrderFilter(null, TestData.OTHER_USER_ID, null, null, null);

        StepVerifier.create(service.list(TestData.user(TestData.USER_ID), filter, PAGE,
                        OrderQueryService.DEFAULT_SORT))
                .expectError(ValidationException.class)
                .verify();
        StepVerifier.create(service.list(TestData.user(TestData.USER_ID),
                        new OrderFilter(null, null, TestData.VENDOR_A, null, null), PAGE,
                        OrderQueryService.DEFAULT_SORT))
                .expectError(ValidationException.class)
                .verify();
        StepVerifier.create(service.list(TestData.user(TestData.USER_ID), new OrderFilter(null, null, null, FROM, null),
                        PAGE, OrderQueryService.DEFAULT_SORT))
                .expectError(ValidationException.class)
                .verify();
        verify(store.repository(), never()).findByUser(anyString(), any(), any(), any());
        verify(store.repository(), never()).search(any(), any(), any());
    }
}
