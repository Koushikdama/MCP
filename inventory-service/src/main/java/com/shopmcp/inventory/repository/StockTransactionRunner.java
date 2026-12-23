package com.shopmcp.inventory.repository;

import com.google.api.gax.rpc.ApiException;
import com.google.api.gax.rpc.StatusCode;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.FirestoreException;
import com.shopmcp.inventory.repository.support.FirestoreReactive;
import io.grpc.Status;
import java.util.function.Function;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Mono;

@Repository
public class StockTransactionRunner {

    private final Firestore firestore;

    public StockTransactionRunner(Firestore firestore) {
        this.firestore = firestore;
    }

    public <T> Mono<T> run(Function<StockTransaction, Mono<T>> work) {
        return FirestoreReactive.transaction(firestore,
                        transaction -> work.apply(new StockTransaction(firestore, transaction)))
                .onErrorMap(StockTransactionRunner::isAlreadyExists, DocumentAlreadyExistsException::new);
    }

    private static boolean isAlreadyExists(Throwable error) {
        for (Throwable current = error; current != null; current = current.getCause()) {
            if (hasAlreadyExistsStatus(current)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasAlreadyExistsStatus(Throwable error) {
        return switch (error) {
            case FirestoreException firestoreError when firestoreError.getStatus() != null ->
                    firestoreError.getStatus().getCode() == Status.Code.ALREADY_EXISTS;
            case ApiException apiError -> apiError.getStatusCode().getCode() == StatusCode.Code.ALREADY_EXISTS;
            default -> false;
        };
    }
}
