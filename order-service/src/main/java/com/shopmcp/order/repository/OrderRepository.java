package com.shopmcp.order.repository;

import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Query;
import com.google.cloud.firestore.Transaction;
import com.shopmcp.order.entity.Fulfilment;
import com.shopmcp.order.entity.Order;
import com.shopmcp.order.entity.OrderStatus;
import com.shopmcp.order.entity.VendorEarning;
import com.shopmcp.order.exception.OrderNotFoundException;
import com.shopmcp.order.exception.OrderNumberCollisionException;
import com.shopmcp.order.repository.support.FirestoreReactive;
import com.shopmcp.order.web.PageQuery;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Stream;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public class OrderRepository {

    static final String COLLECTION = "orders";
    static final String ORDER_NUMBER_GUARD = "uniq_order_numbers";
    private static final List<String> UNPAID_STATUSES = List.of(OrderStatus.PENDING_PAYMENT.name(),
            OrderStatus.PAYMENT_FAILED.name());

    private final Firestore firestore;
    private final OrderDocumentMapper mapper;
    private final FulfilmentDocumentMapper fulfilmentMapper;

    public OrderRepository(Firestore firestore, OrderDocumentMapper mapper,
                           FulfilmentDocumentMapper fulfilmentMapper) {
        this.firestore = firestore;
        this.mapper = mapper;
        this.fulfilmentMapper = fulfilmentMapper;
    }

    public Mono<Order> findById(String orderId) {
        return FirestoreReactive.existing(() -> orders().document(orderId).get())
                .map(mapper::fromSnapshot);
    }

    public Mono<Order> insert(Order order) {
        DocumentReference orderRef = orders().document(order.getId());
        DocumentReference guardRef = firestore.collection(ORDER_NUMBER_GUARD).document(order.getOrderNumber());
        Map<String, Object> guard = Map.of(OrderFields.ORDER_NUMBER, order.getOrderNumber(),
                OrderFields.ID, order.getId(),
                OrderFields.CREATED_AT, DocumentValues.timestamp(order.getCreatedAt()));
        DocumentReference[] references = Stream.concat(Stream.of(guardRef),
                CouponRedemptions.references(firestore, order).stream()).toArray(DocumentReference[]::new);
        return FirestoreReactive.transaction(firestore, transaction ->
                        FirestoreReactive.mono(() -> transaction.getAll(references)).flatMap(snapshots -> {
                            if (snapshots.getFirst().exists()) {
                                return Mono.error(new OrderNumberCollisionException(order.getOrderNumber()));
                            }
                            CouponRedemptions.redeem(transaction, order, snapshots.subList(1, snapshots.size()));
                            transaction.create(orderRef, mapper.toDocument(order));
                            transaction.create(guardRef, guard);
                            writeFulfilments(transaction, order);
                            return Mono.just(order);
                        }))
                .onErrorMap(TransactionErrors::unwrap);
    }

    public Mono<Order> update(String orderId, Consumer<Order> change) {
        return update(orderId, change, order -> List.of());
    }

    public Mono<Order> update(String orderId, Consumer<Order> change,
                              Function<Order, List<VendorEarning>> newEarnings) {
        DocumentReference orderRef = orders().document(orderId);
        return FirestoreReactive.transaction(firestore, transaction ->
                        FirestoreReactive.mono(() -> transaction.get(orderRef)).flatMap(snapshot -> {
                            if (!snapshot.exists()) {
                                return Mono.error(new OrderNotFoundException(orderId));
                            }
                            Order order = mapper.fromSnapshot(snapshot);
                            boolean wasCancelled = order.getStatus() == OrderStatus.CANCELLED;
                            change.accept(order);
                            write(transaction, order);
                            if (!wasCancelled && order.getStatus() == OrderStatus.CANCELLED) {
                                CouponRedemptions.release(firestore, transaction, order);
                            }
                            newEarnings.apply(order).forEach(earning ->
                                    EarningWrites.create(firestore, transaction, earning));
                            return Mono.just(order);
                        }))
                .onErrorMap(TransactionErrors::unwrap);
    }

    public Flux<Order> findByUser(String userId, OrderStatus status, OrderSort sort, PageQuery page) {
        return page(sorted(userQuery(userId, status), sort), page);
    }

    public Mono<Long> countByUser(String userId, OrderStatus status) {
        return FirestoreReactive.count(userQuery(userId, status));
    }

    public Flux<Order> search(OrderSearchCriteria criteria, OrderSort sort, PageQuery page) {
        return page(sorted(searchQuery(criteria), sort), page);
    }

    public Mono<Long> countMatching(OrderSearchCriteria criteria) {
        return FirestoreReactive.count(searchQuery(criteria));
    }

    public Flux<Order> findExpired(Instant now, int limit) {
        Query query = orders()
                .whereIn(OrderFields.STATUS, UNPAID_STATUSES)
                .whereLessThan(OrderFields.EXPIRES_AT, DocumentValues.timestamp(now))
                .orderBy(OrderFields.EXPIRES_AT, Query.Direction.ASCENDING)
                .limit(limit);
        return FirestoreReactive.documents(query).map(mapper::fromSnapshot);
    }

    private Query userQuery(String userId, OrderStatus status) {
        Query query = orders().whereEqualTo(OrderFields.USER_ID, userId);
        return status == null ? query : query.whereEqualTo(OrderFields.STATUS, status.name());
    }

    private Query searchQuery(OrderSearchCriteria criteria) {
        Query query = orders();
        if (criteria.status() != null) {
            query = query.whereEqualTo(OrderFields.STATUS, criteria.status().name());
        }
        if (criteria.userId() != null) {
            query = query.whereEqualTo(OrderFields.USER_ID, criteria.userId());
        }
        if (criteria.vendorId() != null) {
            query = query.whereArrayContains(OrderFields.VENDOR_IDS, criteria.vendorId());
        }
        if (criteria.from() != null) {
            query = query.whereGreaterThanOrEqualTo(OrderFields.CREATED_AT, DocumentValues.timestamp(criteria.from()));
        }
        if (criteria.to() != null) {
            query = query.whereLessThan(OrderFields.CREATED_AT, DocumentValues.timestamp(criteria.to()));
        }
        return query;
    }

    private Query sorted(Query query, OrderSort sort) {
        Query.Direction direction = sort.descending() ? Query.Direction.DESCENDING : Query.Direction.ASCENDING;
        Query ordered = query.orderBy(sort.field().documentField(), direction);
        return sort.field() == OrderSortField.CREATED_AT ? ordered : ordered.orderBy(OrderFields.CREATED_AT, direction);
    }

    private Flux<Order> page(Query query, PageQuery page) {
        return FirestoreReactive.documents(query.offset(page.offset()).limit(page.size()))
                .map(mapper::fromSnapshot);
    }

    void write(Transaction transaction, Order order) {
        transaction.set(reference(order.getId()), mapper.toDocument(order));
        writeFulfilments(transaction, order);
    }

    DocumentReference reference(String orderId) {
        return orders().document(orderId);
    }

    Order read(DocumentSnapshot snapshot) {
        return mapper.fromSnapshot(snapshot);
    }

    private void writeFulfilments(Transaction transaction, Order order) {
        if (!order.isVisibleToVendors()) {
            return;
        }
        CollectionReference fulfilments = firestore.collection(FulfilmentRepository.COLLECTION);
        order.getItems().forEach(item -> transaction.set(fulfilments.document(item.getId()),
                fulfilmentMapper.toDocument(Fulfilment.of(order, item))));
    }

    private CollectionReference orders() {
        return firestore.collection(COLLECTION);
    }
}
