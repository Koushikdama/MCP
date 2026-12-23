package com.shopmcp.payment.repository;

import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Query;
import com.google.cloud.firestore.Transaction;
import com.shopmcp.payment.entity.Payment;
import com.shopmcp.payment.entity.Refund;
import com.shopmcp.payment.repository.support.FirestoreReactive;
import java.util.Collection;
import java.util.List;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public class RefundRepository {

    static final int MAX_IN_VALUES = 30;
    private static final int GUARD_INDEX = 0;
    private static final int PAYMENT_INDEX = 1;

    private final Firestore firestore;

    public RefundRepository(Firestore firestore) {
        this.firestore = firestore;
    }

    public Mono<Refund> findByIdempotencyKey(String idempotencyKey) {
        return FirestoreReactive.existing(() -> keyGuard(idempotencyKey).get())
                .flatMap(guard -> FirestoreReactive.existing(() -> refunds()
                        .document(guard.getString(RefundDocuments.GUARD_REFUND_ID)).get()))
                .map(RefundDocuments::fromSnapshot);
    }

    public Flux<Refund> findByPaymentIdOrderByCreatedAtAsc(String paymentId) {
        Query query = refunds()
                .whereEqualTo(RefundDocuments.PAYMENT_ID, paymentId)
                .orderBy(RefundDocuments.CREATED_AT, Query.Direction.ASCENDING);
        return FirestoreReactive.documents(query).map(RefundDocuments::fromSnapshot);
    }

    public Flux<Refund> findByPaymentIdIn(Collection<String> paymentIds) {
        List<String> ids = List.copyOf(paymentIds);
        return Flux.range(0, chunkCount(ids.size()))
                .map(chunk -> ids.subList(chunk * MAX_IN_VALUES, Math.min(ids.size(), (chunk + 1) * MAX_IN_VALUES)))
                .concatMap(chunk -> FirestoreReactive.documents(refunds()
                        .whereIn(RefundDocuments.PAYMENT_ID, List.copyOf(chunk))))
                .map(RefundDocuments::fromSnapshot);
    }

    public Mono<RefundWriteResult> recordRefund(Refund refund) {
        DocumentReference guard = keyGuard(refund.idempotencyKey());
        DocumentReference payment = firestore.collection(PaymentDocuments.COLLECTION).document(refund.paymentId());
        DocumentReference document = refunds().document(refund.id());
        return FirestoreReactive.transaction(firestore, transaction ->
                        FirestoreReactive.mono(() -> transaction.getAll(guard, payment))
                                .flatMap(snapshots -> decide(transaction, snapshots, refund, guard, payment,
                                        document)))
                .onErrorResume(FirestoreErrors::isAlreadyExists, error ->
                        findByIdempotencyKey(refund.idempotencyKey())
                                .map(existing -> new RefundWriteResult.Replayed(existing.paymentId())));
    }

    public Mono<Boolean> insertIfAbsent(Refund refund) {
        DocumentReference guard = keyGuard(refund.idempotencyKey());
        DocumentReference document = refunds().document(refund.id());
        return FirestoreReactive.transaction(firestore, transaction ->
                        FirestoreReactive.mono(() -> transaction.get(guard))
                                .map(snapshot -> !snapshot.exists() && create(transaction, guard, document, refund)))
                .onErrorResume(FirestoreErrors::isAlreadyExists, error -> Mono.just(false));
    }

    private boolean create(Transaction transaction, DocumentReference guard, DocumentReference document,
                           Refund refund) {
        transaction.create(guard, RefundDocuments.keyGuard(guard.getId(), refund));
        transaction.create(document, RefundDocuments.toDocument(refund));
        return true;
    }

    private Mono<RefundWriteResult> decide(Transaction transaction, List<DocumentSnapshot> snapshots, Refund refund,
                                           DocumentReference guard, DocumentReference payment,
                                           DocumentReference document) {
        DocumentSnapshot guardSnapshot = snapshots.get(GUARD_INDEX);
        DocumentSnapshot paymentSnapshot = snapshots.get(PAYMENT_INDEX);
        if (guardSnapshot.exists()) {
            return Mono.just(new RefundWriteResult.Replayed(guardSnapshot.getString(RefundDocuments.PAYMENT_ID)));
        }
        if (!paymentSnapshot.exists()) {
            return Mono.empty();
        }
        Payment current = PaymentDocuments.fromSnapshot(paymentSnapshot);
        if (!current.isFullyRefundableBy(refund.amount())) {
            return Mono.just(new RefundWriteResult.Rejected(current));
        }
        Payment refunded = current.refunded(refund.amount(), refund.createdAt());
        create(transaction, guard, document, refund);
        transaction.update(payment, PaymentDocuments.refundUpdate(refunded));
        return Mono.just(new RefundWriteResult.Recorded(refunded));
    }

    private static int chunkCount(int size) {
        return (size + MAX_IN_VALUES - 1) / MAX_IN_VALUES;
    }

    private DocumentReference keyGuard(String idempotencyKey) {
        return firestore.collection(RefundDocuments.KEY_GUARD_COLLECTION)
                .document(IdempotencyKeyHashes.documentId(idempotencyKey));
    }

    private CollectionReference refunds() {
        return firestore.collection(RefundDocuments.COLLECTION);
    }
}
