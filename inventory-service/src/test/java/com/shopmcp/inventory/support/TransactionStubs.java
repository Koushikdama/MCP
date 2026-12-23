package com.shopmcp.inventory.support;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.shopmcp.inventory.repository.StockTransaction;
import com.shopmcp.inventory.repository.StockTransactionRunner;
import java.util.function.Function;
import reactor.core.publisher.Mono;

public final class TransactionStubs {

    private TransactionStubs() {
    }

    @SuppressWarnings("unchecked")
    public static void runInside(StockTransactionRunner runner, StockTransaction transaction) {
        when(runner.run(any())).thenAnswer(invocation ->
                ((Function<StockTransaction, Mono<Object>>) invocation.getArgument(0)).apply(transaction));
    }
}
