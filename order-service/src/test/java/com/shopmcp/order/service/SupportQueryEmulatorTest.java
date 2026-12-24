package com.shopmcp.order.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.cloud.firestore.Firestore;
import com.shopmcp.order.client.NotificationClient;
import com.shopmcp.order.dto.request.CreateSupportQueryRequest;
import com.shopmcp.order.dto.response.SupportMessageResponse;
import com.shopmcp.order.dto.response.SupportQueryResponse;
import com.shopmcp.order.entity.Order;
import com.shopmcp.order.entity.SupportAuthor;
import com.shopmcp.order.entity.SupportQueryStatus;
import com.shopmcp.order.entity.SupportQueryType;
import com.shopmcp.order.exception.OrderNotFoundException;
import com.shopmcp.order.exception.SupportQueryClosedException;
import com.shopmcp.order.exception.SupportQueryNotFoundException;
import com.shopmcp.order.exception.ValidationException;
import com.shopmcp.order.mapper.SupportQueryMapper;
import com.shopmcp.order.repository.FulfilmentDocumentMapper;
import com.shopmcp.order.repository.OrderDocumentMapper;
import com.shopmcp.order.repository.OrderRepository;
import com.shopmcp.order.repository.SupportQueryRepository;
import com.shopmcp.order.security.CurrentUser;
import com.shopmcp.order.support.EmulatorFirestore;
import com.shopmcp.order.support.TestData;
import com.shopmcp.order.util.Ids;
import com.shopmcp.order.web.PageQuery;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@EnabledIfEnvironmentVariable(named = EmulatorFirestore.HOST_VARIABLE, matches = ".+")
class SupportQueryEmulatorTest {

    private static Firestore firestore;
    private static OrderRepository orders;

    private final CurrentUser customer = TestData.user(Ids.newId());
    private final CurrentUser other = TestData.user(Ids.newId());
    private final CurrentUser staff = TestData.staff("support:manage");
    private final NotificationClient notificationClient = mock(NotificationClient.class);
    private SupportQueryService service;

    @BeforeAll
    static void connect() {
        firestore = EmulatorFirestore.create();
        orders = new OrderRepository(firestore, new OrderDocumentMapper(), new FulfilmentDocumentMapper());
    }

    @AfterAll
    static void close() throws Exception {
        firestore.close();
    }

    @BeforeEach
    void setUp() {
        when(notificationClient.send(any())).thenReturn(Mono.empty());
        service = new SupportQueryService(new SupportQueryRepository(firestore), orders,
                new SupportNotifier(notificationClient), new SupportQueryMapper(), TestData.CLOCK);
    }

    @Test
    void conversationRunsFromOpenToClosed() {
        Order order = orders.insert(TestData.confirmedOrder(customer.userId())).block();
        SupportQueryResponse opened = service.open(customer, request(order.getId())).block();
        assertThat(opened.status()).isEqualTo(SupportQueryStatus.OPEN);
        assertThat(opened.orderNumber()).isEqualTo(order.getOrderNumber());

        assertThat(service.reply(staff, opened.id(), "On its way").block().status())
                .isEqualTo(SupportQueryStatus.ANSWERED);
        SupportQueryResponse again = service.reply(customer, opened.id(), "Thanks").block();
        assertThat(again.status()).isEqualTo(SupportQueryStatus.OPEN);
        assertThat(again.messages()).extracting(SupportMessageResponse::author)
                .containsExactly(SupportAuthor.CUSTOMER, SupportAuthor.STAFF, SupportAuthor.CUSTOMER);
        assertThat(again.messages()).allSatisfy(message -> assertThat(message.authorId()).isNull());
        assertThat(service.close(staff, opened.id()).block().status()).isEqualTo(SupportQueryStatus.CLOSED);
        StepVerifier.create(service.reply(customer, opened.id(), "One more"))
                .expectError(SupportQueryClosedException.class).verify();
        verify(notificationClient).send(argThat(sent -> "SUPPORT_REPLY".equals(sent.type())
                && customer.userId().equals(sent.recipientId())));
        verify(notificationClient, times(2)).send(argThat(sent -> "ADMINS".equals(sent.recipientType())
                && sent.recipientId() == null));
    }

    @Test
    void customersOnlyReachTheirOwnQueriesAndOrders() {
        String id = service.open(customer, request(null)).block().id();
        Order foreign = orders.insert(TestData.confirmedOrder(other.userId())).block();

        StepVerifier.create(service.open(customer, request(foreign.getId())))
                .expectError(OrderNotFoundException.class).verify();
        StepVerifier.create(service.get(other, id)).expectError(SupportQueryNotFoundException.class).verify();
        StepVerifier.create(service.reply(other, id, "hello")).expectError(SupportQueryNotFoundException.class)
                .verify();
        StepVerifier.create(service.list(other, customer.userId(), null, null, PageQuery.of(0, 20)))
                .expectError(ValidationException.class).verify();
        assertThat(service.list(other, null, null, null, PageQuery.of(0, 20)).block().totalElements()).isZero();
        assertThat(service.list(customer, null, null, null, PageQuery.of(0, 20)).block().content())
                .singleElement().satisfies(query -> {
                    assertThat(query.userEmail()).isNull();
                    assertThat(query.messages()).isNull();
                });
        assertThat(service.list(staff, customer.userId(), SupportQueryType.QUERY, SupportQueryStatus.OPEN,
                PageQuery.of(0, 20)).block().content()).singleElement()
                .satisfies(query -> assertThat(query.userId()).isEqualTo(customer.userId()));
    }

    private static CreateSupportQueryRequest request(String orderId) {
        return new CreateSupportQueryRequest(SupportQueryType.QUERY, "Where is it?", "No news yet", orderId);
    }
}
