package com.shopmcp.notification.repository;

import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.WriteBatch;
import com.shopmcp.notification.repository.support.FirestoreReactive;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.stream.IntStream;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

final class FirestoreBatches {

    static final int MAX_WRITES_PER_BATCH = 500;

    private FirestoreBatches() {
    }

    static <T> Mono<Integer> write(Firestore firestore, List<T> items, BiConsumer<WriteBatch, T> operation) {
        return Flux.fromIterable(partition(items))
                .concatMap(chunk -> commit(firestore, chunk, operation))
                .reduce(0, Integer::sum);
    }

    private static <T> Mono<Integer> commit(Firestore firestore, List<T> chunk, BiConsumer<WriteBatch, T> operation) {
        return Mono.defer(() -> {
            WriteBatch batch = firestore.batch();
            chunk.forEach(item -> operation.accept(batch, item));
            return FirestoreReactive.mono(batch::commit).thenReturn(chunk.size());
        });
    }

    private static <T> List<List<T>> partition(List<T> items) {
        int chunks = (items.size() + MAX_WRITES_PER_BATCH - 1) / MAX_WRITES_PER_BATCH;
        return IntStream.range(0, chunks)
                .mapToObj(index -> items.subList(index * MAX_WRITES_PER_BATCH,
                        Math.min(items.size(), (index + 1) * MAX_WRITES_PER_BATCH)))
                .toList();
    }
}
