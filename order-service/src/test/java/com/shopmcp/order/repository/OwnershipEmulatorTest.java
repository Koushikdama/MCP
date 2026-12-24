package com.shopmcp.order.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.google.cloud.firestore.Firestore;
import com.shopmcp.order.client.NotificationClient;
import com.shopmcp.order.entity.Order;
import com.shopmcp.order.exception.FulfilmentNotFoundException;
import com.shopmcp.order.exception.OrderNotFoundException;
import com.shopmcp.order.mapper.FulfilmentMapper;
import com.shopmcp.order.mapper.OrderMapper;
import com.shopmcp.order.security.CurrentUser;
import com.shopmcp.order.service.EarningCalculator;
import com.shopmcp.order.service.FulfilmentFilter;
import com.shopmcp.order.service.FulfilmentService;
import com.shopmcp.order.service.OrderNotifier;
import com.shopmcp.order.service.OrderQueryService;
import com.shopmcp.order.service.OrderStateMachine;
import com.shopmcp.order.service.StoreContextService;
import com.shopmcp.order.support.EmulatorFirestore;
import com.shopmcp.order.support.TestData;
import com.shopmcp.order.util.Ids;
import com.shopmcp.order.web.PageQuery;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@EnabledIfEnvironmentVariable(named = EmulatorFirestore.HOST_VARIABLE, matches = ".+")
class OwnershipEmulatorTest {

    private static Firestore firestore;
    private static OrderRepository repository;
    private static OrderQueryService queries;
    private static FulfilmentService fulfilments;
    private static StoreContextService stores;

    @BeforeAll
    static void connect() {
        firestore = EmulatorFirestore.create();
        FulfilmentDocumentMapper fulfilmentDocuments = new FulfilmentDocumentMapper();
        repository = new OrderRepository(firestore, new OrderDocumentMapper(), fulfilmentDocuments);
        OrderMapper orderMapper = new OrderMapper();
        queries = new OrderQueryService(repository, orderMapper);
        stores = mock(StoreContextService.class);
        fulfilments = new FulfilmentService(repository, new FulfilmentRepository(firestore, fulfilmentDocuments),
                stores, new OrderStateMachine(), new EarningCalculator(TestData.orderProperties()),
                new OrderNotifier(mock(NotificationClient.class)), orderMapper,
                new FulfilmentMapper(orderMapper), TestData.CLOCK);
    }

    @AfterAll
    static void close() throws Exception {
        firestore.close();
    }

    @Test
    void userCannotReadAnotherUsersOrder() {
        String userA = Ids.newId();
        String userB = Ids.newId();
        Order orderOfB = TestData.confirmedOrder(userB);
        StepVerifier.create(repository.insert(orderOfB)).expectNextCount(1).verifyComplete();

        StepVerifier.create(queries.getForUser(userA, orderOfB.getId()))
                .expectError(OrderNotFoundException.class)
                .verify();
        StepVerifier.create(queries.listForUser(userA, null, PageQuery.of(0, 20), OrderQueryService.DEFAULT_SORT))
                .assertNext(page -> assertThat(page.content()).isEmpty())
                .verifyComplete();
        StepVerifier.create(queries.getForUser(userB, orderOfB.getId()))
                .assertNext(order -> assertThat(order.id()).isEqualTo(orderOfB.getId()))
                .verifyComplete();
    }

    @Test
    void storeOwnerCannotSeeAnotherStoresLines() {
        String vendorA = Ids.newId();
        String vendorB = Ids.newId();
        CurrentUser ownerB = TestData.vendorUser(Ids.newId());
        when(stores.requireOwnStoreId(ownerB.userId())).thenReturn(Mono.just(vendorB));
        Order onlyA = TestData.confirmedOrder(Ids.newId());
        onlyA.getItems().forEach(item -> item.setVendorId(vendorA));
        Order shared = TestData.confirmedOrder(Ids.newId());
        shared.getItems().get(0).setVendorId(vendorA);
        shared.getItems().get(1).setVendorId(vendorB);
        StepVerifier.create(repository.insert(onlyA).then(repository.insert(shared))).expectNextCount(1)
                .verifyComplete();

        StepVerifier.create(fulfilments.get(ownerB, onlyA.getItems().getFirst().getId()))
                .expectError(FulfilmentNotFoundException.class)
                .verify();
        StepVerifier.create(fulfilments.get(ownerB, shared.getItems().get(1).getId()))
                .assertNext(view -> assertThat(view.productId()).isEqualTo(TestData.PRODUCT_B))
                .verifyComplete();
        StepVerifier.create(fulfilments.list(ownerB, new FulfilmentFilter(null, null, null, null, null),
                        PageQuery.of(0, 20)))
                .assertNext(page -> {
                    assertThat(page.totalElements()).isEqualTo(1);
                    assertThat(page.content()).singleElement().satisfies(view -> {
                        assertThat(view.orderId()).isEqualTo(shared.getId());
                        assertThat(view.productId()).isEqualTo(TestData.PRODUCT_B);
                        assertThat(view.userId()).isNull();
                    });
                })
                .verifyComplete();
    }
}
