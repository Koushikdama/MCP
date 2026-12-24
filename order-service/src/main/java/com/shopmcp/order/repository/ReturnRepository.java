package com.shopmcp.order.repository;

import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Query;
import com.google.cloud.firestore.Transaction;
import com.shopmcp.order.entity.EarningStatus;
import com.shopmcp.order.entity.Order;
import com.shopmcp.order.entity.ReturnRequest;
import com.shopmcp.order.entity.ReturnStatus;
import com.shopmcp.order.entity.VendorEarning;
import com.shopmcp.order.exception.OrderNotFoundException;
import com.shopmcp.order.exception.ReturnNotAllowedException;
import com.shopmcp.order.exception.ReturnNotFoundException;
import com.shopmcp.order.repository.support.FirestoreReactive;
import com.shopmcp.order.web.PageQuery;
import java.time.Instant;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public class ReturnRepository {

    private static final int ORDER = 0;
    private static final int EARNING = 1;
    private static final String ALREADY_PAID_OUT = "The seller has already been paid for this item. "
            + "Contact support instead.";

    private final Firestore firestore;
    private final OrderRepository orderRepository;

    public ReturnRepository(Firestore firestore, OrderRepository orderRepository) {
        this.firestore = firestore;
        this.orderRepository = orderRepository;
    }

    public Mono<ReturnRequest> create(String orderId, String itemId, Function<Order, ReturnRequest> requestOf) {
        return FirestoreReactive.transaction(firestore, transaction ->
                        orderAndEarning(transaction, orderId, itemId).map(snapshots -> {
                            if (!snapshots.get(ORDER).exists()) {
                                throw new OrderNotFoundException(orderId);
                            }
                            Order order = orderRepository.read(snapshots.get(ORDER));
                            ReturnRequest request = requestOf.apply(order);
                            requireNotPaidOut(snapshots.get(EARNING));
                            transaction.create(returns().document(request.id()), ReturnDocuments.toDocument(request));
                            orderRepository.write(transaction, order);
                            changeEarning(transaction, snapshots.get(EARNING),
                                    earning -> earning.onHold(request.updatedAt()));
                            return request;
                        }))
                .onErrorMap(TransactionErrors::unwrap);
    }

    public Mono<ReturnRequest> change(String returnId, BiFunction<ReturnRequest, Order, ReturnRequest> change) {
        DocumentReference reference = returns().document(returnId);
        return FirestoreReactive.transaction(firestore, transaction ->
                        FirestoreReactive.mono(() -> transaction.get(reference)).flatMap(snapshot -> {
                            if (!snapshot.exists()) {
                                return Mono.error(new ReturnNotFoundException(returnId));
                            }
                            ReturnRequest current = ReturnDocuments.fromSnapshot(snapshot);
                            return orderAndEarning(transaction, current.orderId(), current.itemId())
                                    .map(snapshots -> apply(transaction, current, snapshots, change));
                        }))
                .onErrorMap(TransactionErrors::unwrap);
    }

    public Mono<ReturnRequest> findById(String returnId) {
        return FirestoreReactive.existing(() -> returns().document(returnId).get())
                .map(ReturnDocuments::fromSnapshot);
    }

    public Flux<ReturnRequest> search(ReturnSearchCriteria criteria, PageQuery page) {
        return FirestoreReactive.documents(query(criteria)
                        .orderBy(ReturnDocuments.REQUESTED_AT, Query.Direction.DESCENDING)
                        .offset(page.offset())
                        .limit(page.size()))
                .map(ReturnDocuments::fromSnapshot);
    }

    public Mono<Long> count(ReturnSearchCriteria criteria) {
        return FirestoreReactive.count(query(criteria));
    }

    public Flux<ReturnRequest> findUnfinished(Instant changedBefore, int limit) {
        return FirestoreReactive.documents(returns()
                        .whereEqualTo(ReturnDocuments.STATUS, ReturnStatus.ACCEPTED.name())
                        .whereLessThan(ReturnDocuments.UPDATED_AT, DocumentValues.timestamp(changedBefore))
                        .orderBy(ReturnDocuments.UPDATED_AT, Query.Direction.ASCENDING)
                        .limit(limit))
                .map(ReturnDocuments::fromSnapshot);
    }

    private ReturnRequest apply(Transaction transaction, ReturnRequest current, List<DocumentSnapshot> snapshots,
                                BiFunction<ReturnRequest, Order, ReturnRequest> change) {
        Order order = orderRepository.read(snapshots.get(ORDER));
        ReturnRequest changed = change.apply(current, order);
        if (changed.equals(current)) {
            return current;
        }
        transaction.set(returns().document(changed.id()), ReturnDocuments.toDocument(changed));
        orderRepository.write(transaction, order);
        switch (changed.status()) {
            case REJECTED, CANCELLED -> changeEarning(transaction, snapshots.get(EARNING),
                    earning -> earning.released(changed.updatedAt()));
            case COMPLETED -> changeEarning(transaction, snapshots.get(EARNING), earning -> earning.reducedTo(
                    order.findItem(changed.itemId()).orElseThrow().keptAmount(), changed.updatedAt()));
            default -> { }
        }
        return changed;
    }

    private static void requireNotPaidOut(DocumentSnapshot snapshot) {
        if (snapshot.exists() && EarningDocuments.earning(snapshot).status() == EarningStatus.PAID) {
            throw new ReturnNotAllowedException(ALREADY_PAID_OUT);
        }
    }

    private void changeEarning(Transaction transaction, DocumentSnapshot snapshot,
                               UnaryOperator<VendorEarning> change) {
        if (!snapshot.exists()) {
            return;
        }
        VendorEarning earning = EarningDocuments.earning(snapshot);
        if (earning.isOpen()) {
            EarningWrites.replace(firestore, transaction, earning, change.apply(earning));
        }
    }

    private Mono<List<DocumentSnapshot>> orderAndEarning(Transaction transaction, String orderId, String itemId) {
        return FirestoreReactive.mono(() -> transaction.getAll(orderRepository.reference(orderId),
                EarningWrites.reference(firestore, itemId)));
    }

    private Query query(ReturnSearchCriteria criteria) {
        Query query = returns();
        if (criteria.userId() != null) {
            query = query.whereEqualTo(ReturnDocuments.USER_ID, criteria.userId());
        }
        if (criteria.vendorId() != null) {
            query = query.whereEqualTo(ReturnDocuments.VENDOR_ID, criteria.vendorId());
        }
        return criteria.status() == null ? query
                : query.whereEqualTo(ReturnDocuments.STATUS, criteria.status().name());
    }

    private CollectionReference returns() {
        return firestore.collection(ReturnDocuments.COLLECTION);
    }
}
