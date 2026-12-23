package com.shopmcp.user.repository;

import com.google.cloud.firestore.Firestore;
import com.shopmcp.user.exception.ShopException;
import com.shopmcp.user.repository.support.FirestoreReactive;
import java.util.function.Function;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

@Component
public class TransactionRunner {

    private final Firestore firestore;

    public TransactionRunner(Firestore firestore) {
        this.firestore = firestore;
    }

    public <T> Mono<T> run(Function<Tx, Mono<T>> body) {
        return FirestoreReactive.transaction(firestore, transaction -> body.apply(new Tx(transaction)))
                .onErrorMap(TransactionRunner::unwrap);
    }

    static Throwable unwrap(Throwable error) {
        Throwable current = error;
        while (current != null) {
            if (current instanceof ShopException) {
                return current;
            }
            current = current.getCause();
        }
        return error;
    }
}
