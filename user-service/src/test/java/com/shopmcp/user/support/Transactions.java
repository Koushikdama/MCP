package com.shopmcp.user.support;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import com.shopmcp.user.repository.TransactionRunner;
import com.shopmcp.user.repository.Tx;
import java.util.function.Function;
import reactor.core.publisher.Mono;

public final class Transactions {

    private Transactions() {
    }

    public static Tx passThrough(TransactionRunner runner) {
        Tx tx = mock(Tx.class);
        lenient().when(runner.run(any())).thenAnswer(invocation -> {
            Function<Tx, Mono<?>> body = invocation.getArgument(0);
            return Mono.defer(() -> body.apply(tx));
        });
        return tx;
    }
}
