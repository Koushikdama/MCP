package com.shopmcp.order.support;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.shopmcp.order.entity.Fulfilment;
import com.shopmcp.order.entity.Order;
import com.shopmcp.order.exception.OrderNotFoundException;
import com.shopmcp.order.repository.FulfilmentRepository;
import com.shopmcp.order.repository.OrderDocumentMapper;
import com.shopmcp.order.repository.OrderRepository;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import reactor.core.publisher.Mono;

public final class OrderStore {

    private final OrderDocumentMapper mapper = new OrderDocumentMapper();
    private final Map<String, Map<String, Object>> documents = new ConcurrentHashMap<>();
    private final OrderRepository repository;

    public OrderStore() {
        this(mock(OrderRepository.class));
    }

    public OrderStore(OrderRepository repository) {
        this.repository = repository;
        when(repository.findById(anyString())).thenAnswer(invocation ->
                Mono.defer(() -> Mono.justOrEmpty(find(invocation.getArgument(0)))));
        when(repository.insert(any())).thenAnswer(invocation -> Mono.defer(() -> {
            Order order = invocation.getArgument(0);
            documents.put(order.getId(), mapper.toDocument(order));
            return Mono.just(get(order.getId()));
        }));
        when(repository.update(anyString(), any(), any())).thenAnswer(invocation ->
                repository.update(invocation.getArgument(0), invocation.<Consumer<Order>>getArgument(1)));
        when(repository.update(anyString(), any())).thenAnswer(invocation -> Mono.defer(() -> {
            String orderId = invocation.getArgument(0);
            Consumer<Order> change = invocation.getArgument(1);
            Map<String, Object> document = documents.get(orderId);
            if (document == null) {
                return Mono.error(new OrderNotFoundException(orderId));
            }
            Order order = mapper.fromData(document);
            change.accept(order);
            documents.put(orderId, mapper.toDocument(order));
            return Mono.just(get(orderId));
        }));
    }

    public OrderRepository repository() {
        return repository;
    }

    public FulfilmentRepository fulfilments() {
        return fulfilments(mock(FulfilmentRepository.class));
    }

    public FulfilmentRepository fulfilments(FulfilmentRepository fulfilmentRepository) {
        when(fulfilmentRepository.findById(anyString())).thenAnswer(invocation ->
                Mono.defer(() -> Mono.justOrEmpty(findFulfilment(invocation.getArgument(0)))));
        return fulfilmentRepository;
    }

    public Fulfilment fulfilment(String fulfilmentId) {
        return findFulfilment(fulfilmentId);
    }

    public Order save(Order order) {
        documents.put(order.getId(), mapper.toDocument(order));
        return get(order.getId());
    }

    public Order get(String orderId) {
        return mapper.fromData(documents.get(orderId));
    }

    public Order only() {
        return mapper.fromData(documents.values().iterator().next());
    }

    public int size() {
        return documents.size();
    }

    private Fulfilment findFulfilment(String fulfilmentId) {
        return documents.values().stream()
                .map(mapper::fromData)
                .filter(Order::isVisibleToVendors)
                .flatMap(order -> order.findItem(fulfilmentId).map(item -> Fulfilment.of(order, item)).stream())
                .findFirst()
                .orElse(null);
    }

    private Order find(String orderId) {
        Map<String, Object> document = documents.get(orderId);
        return document == null ? null : mapper.fromData(document);
    }
}
