package com.shopmcp.payment.repository;

import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Query;
import com.google.cloud.firestore.Transaction;
import com.shopmcp.payment.entity.Payment;
import com.shopmcp.payment.repository.support.FirestoreReactive;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public class PaymentRepository {

    private final Firestore firestore;

    public PaymentRepository(Firestore firestore) {
        this.firestore = firestore;
    }

    public Mono<Payment> findById(String paymentId) {
        return FirestoreReactive.existing(() -> payments().document(paymentId).get())
                .map(PaymentDocuments::fromSnapshot);
    }

    public Mono<Payment> findByIdAndUserId(String paymentId, String userId) {
        return findById(paymentId).filter(payment -> payment.userId().equals(userId));
    }

    public Flux<Payment> findByOrderIdAndUserIdOrderByCreatedAtDesc(String orderId, String userId) {
        Query query = payments()
                .whereEqualTo(PaymentDocuments.ORDER_ID, orderId)
                .whereEqualTo(PaymentDocuments.USER_ID, userId)
                .orderBy(PaymentDocuments.CREATED_AT, Query.Direction.DESCENDING);
        return FirestoreReactive.documents(query).map(PaymentDocuments::fromSnapshot);
    }

    public Mono<Payment> findByIdempotencyKey(String idempotencyKey) {
        return FirestoreReactive.existing(() -> keyGuard(idempotencyKey).get())
                .flatMap(guard -> findById(guard.getString(PaymentDocuments.GUARD_PAYMENT_ID)));
    }

    public Mono<PaymentInsertResult> insertIfAbsent(Payment payment) {
        DocumentReference guard = keyGuard(payment.idempotencyKey());
        DocumentReference document = payments().document(payment.id());
        return FirestoreReactive.transaction(firestore, transaction ->
                        FirestoreReactive.mono(() -> transaction.get(guard))
                                .flatMap(snapshot -> snapshot.exists()
                                        ? existingInTransaction(transaction, snapshot)
                                        : Mono.fromSupplier(() -> create(transaction, guard, document, payment))))
                .onErrorResume(FirestoreErrors::isAlreadyExists, error ->
                        findByIdempotencyKey(payment.idempotencyKey()).map(PaymentInsertResult::existing));
    }

    private Mono<PaymentInsertResult> existingInTransaction(Transaction transaction, DocumentSnapshot guard) {
        DocumentReference existing = payments().document(guard.getString(PaymentDocuments.GUARD_PAYMENT_ID));
        return FirestoreReactive.mono(() -> transaction.get(existing))
                .filter(DocumentSnapshot::exists)
                .map(snapshot -> PaymentInsertResult.existing(PaymentDocuments.fromSnapshot(snapshot)));
    }

    private PaymentInsertResult create(Transaction transaction, DocumentReference guard, DocumentReference document,
                                       Payment payment) {
        transaction.create(guard, PaymentDocuments.keyGuard(guard.getId(), payment));
        transaction.create(document, PaymentDocuments.toDocument(payment));
        return PaymentInsertResult.created(payment);
    }

    private DocumentReference keyGuard(String idempotencyKey) {
        return firestore.collection(PaymentDocuments.KEY_GUARD_COLLECTION)
                .document(IdempotencyKeyHashes.documentId(idempotencyKey));
    }

    private CollectionReference payments() {
        return firestore.collection(PaymentDocuments.COLLECTION);
    }
}
