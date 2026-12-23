package com.shopmcp.order.support;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.shopmcp.order.entity.IdempotencyRecord;
import com.shopmcp.order.entity.IdempotencyStatus;
import com.shopmcp.order.repository.ClaimResult;
import com.shopmcp.order.repository.IdempotencyRepository;
import com.shopmcp.order.service.IdempotencyService;
import com.shopmcp.order.service.OrderMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import reactor.core.publisher.Mono;

public final class IdempotencyStubs {

    private final IdempotencyRepository repository = mock(IdempotencyRepository.class);
    private final Map<String, IdempotencyRecord> records = new ConcurrentHashMap<>();
    private final IdempotencyService service;

    public IdempotencyStubs() {
        when(repository.claim(any(), any(), any())).thenAnswer(invocation -> Mono.fromSupplier(() -> {
            IdempotencyRecord candidate = invocation.getArgument(0);
            IdempotencyRecord existing = records.putIfAbsent(candidate.id(), candidate);
            return existing == null ? new ClaimResult.Acquired(candidate) : new ClaimResult.Existing(existing);
        }));
        when(repository.complete(anyString(), anyInt(), any(), any(), any())).thenAnswer(invocation ->
                Mono.fromRunnable(() -> {
                    String id = invocation.getArgument(0);
                    IdempotencyRecord claim = records.get(id);
                    records.put(id, new IdempotencyRecord(id, claim.userId(), claim.scope(), claim.idempotencyKey(),
                            claim.requestHash(), IdempotencyStatus.COMPLETED, invocation.getArgument(1),
                            invocation.getArgument(2), invocation.getArgument(3), claim.createdAt(),
                            invocation.getArgument(4), claim.expiresAt()));
                }));
        when(repository.delete(anyString())).thenAnswer(invocation ->
                Mono.fromRunnable(() -> records.remove((String) invocation.getArgument(0))));
        service = new IdempotencyService(repository, JsonMappers.responseMapper(), TestData.orderProperties(),
                new OrderMetrics(new SimpleMeterRegistry()), TestData.CLOCK);
    }

    public IdempotencyService service() {
        return service;
    }

    public IdempotencyRepository repository() {
        return repository;
    }

    public Map<String, IdempotencyRecord> records() {
        return records;
    }
}
