package com.shopmcp.notification.repository.support;

import com.google.api.core.ApiFuture;
import com.google.api.core.ApiFutureCallback;
import com.google.api.core.ApiFutures;
import com.google.api.core.SettableApiFuture;
import com.google.api.gax.rpc.ApiException;
import com.google.api.gax.rpc.StatusCode;
import com.google.cloud.firestore.AggregateQuerySnapshot;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.FirestoreException;
import com.google.cloud.firestore.Query;
import com.google.cloud.firestore.Transaction;
import com.google.common.util.concurrent.MoreExecutors;
import com.shopmcp.notification.exception.DownstreamUnavailableException;
import io.grpc.Status;
import java.util.function.Function;
import java.util.function.Supplier;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

public final class FirestoreReactive {

    public static final String SERVICE_NAME = "firestore";

    private FirestoreReactive() {
    }

    public static <T> Mono<T> mono(Supplier<ApiFuture<T>> futureSupplier) {
        return Mono.<T>create(sink -> {
            ApiFuture<T> future = futureSupplier.get();
            ApiFutures.addCallback(future, new ApiFutureCallback<>() {
                @Override
                public void onSuccess(T result) {
                    sink.success(result);
                }

                @Override
                public void onFailure(Throwable error) {
                    sink.error(translate(error));
                }
            }, MoreExecutors.directExecutor());
            sink.onCancel(() -> future.cancel(false));
        });
    }

    public static Mono<DocumentSnapshot> existing(Supplier<ApiFuture<DocumentSnapshot>> futureSupplier) {
        return mono(futureSupplier).filter(DocumentSnapshot::exists);
    }

    public static Flux<DocumentSnapshot> documents(Query query) {
        return mono(query::get).flatMapIterable(snapshot -> snapshot.getDocuments());
    }

    public static Mono<Long> count(Query query) {
        return mono(() -> query.count().get()).map(AggregateQuerySnapshot::getCount);
    }

    public static <T> Mono<T> transaction(Firestore firestore, Function<Transaction, Mono<T>> body) {
        return mono(() -> firestore.runAsyncTransaction(transaction -> toFuture(body.apply(transaction))));
    }

    static <T> ApiFuture<T> toFuture(Mono<T> mono) {
        SettableApiFuture<T> future = SettableApiFuture.create();
        mono.subscribe(future::set, future::setException, () -> future.set(null));
        return future;
    }

    static Throwable translate(Throwable error) {
        return isUnavailable(error) ? new DownstreamUnavailableException(SERVICE_NAME, error) : error;
    }

    private static boolean isUnavailable(Throwable error) {
        return switch (error) {
            case FirestoreException firestore when firestore.getStatus() != null ->
                    firestore.getStatus().getCode() == Status.Code.UNAVAILABLE
                            || firestore.getStatus().getCode() == Status.Code.DEADLINE_EXCEEDED;
            case ApiException api -> api.getStatusCode().getCode() == StatusCode.Code.UNAVAILABLE
                    || api.getStatusCode().getCode() == StatusCode.Code.DEADLINE_EXCEEDED;
            default -> false;
        };
    }
}
