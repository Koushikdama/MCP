package com.shopmcp.order.service;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.shopmcp.order.config.OrderProperties;
import com.shopmcp.order.entity.IdempotencyRecord;
import com.shopmcp.order.exception.FinalOutcome;
import com.shopmcp.order.exception.IdempotencyKeyReusedException;
import com.shopmcp.order.exception.IdempotencyRequestInProgressException;
import com.shopmcp.order.exception.ProblemProperties;
import com.shopmcp.order.exception.ShopException;
import com.shopmcp.order.repository.ClaimResult;
import com.shopmcp.order.repository.IdempotencyRepository;
import com.shopmcp.order.web.CorrelationId;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;
import reactor.util.context.ContextView;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

@Service
public class IdempotencyService {

    private static final Logger log = LoggerFactory.getLogger(IdempotencyService.class);
    private static final String HASH_ALGORITHM = "SHA-256";
    private static final String METHOD = "POST ";
    private static final String LINE_BREAK = "\n";
    private static final String KEY_SEPARATOR = "|";
    private static final String TYPE = "type";
    private static final String TITLE = "title";
    private static final String STATUS = "status";
    private static final String DETAIL = "detail";
    private static final String INSTANCE = "instance";

    private final IdempotencyRepository repository;
    private final JsonMapper responseMapper;
    private final JsonMapper canonicalMapper;
    private final OrderProperties.Idempotency properties;
    private final OrderMetrics metrics;
    private final Clock clock;

    public IdempotencyService(IdempotencyRepository repository, JsonMapper responseMapper,
                              OrderProperties orderProperties, OrderMetrics metrics, Clock clock) {
        this.repository = repository;
        this.responseMapper = responseMapper;
        this.canonicalMapper = JsonMapper.builder()
                .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
                .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
                .changeDefaultPropertyInclusion(value -> value.withValueInclusion(JsonInclude.Include.NON_NULL))
                .build();
        this.properties = orderProperties.idempotency();
        this.metrics = metrics;
        this.clock = clock;
    }

    public Mono<IdempotentResult> execute(IdempotentRequest request, Supplier<Mono<IdempotentResult>> action) {
        return Mono.defer(() -> {
            Instant now = clock.instant();
            String requestHash = hash(request.path(), request.body());
            IdempotencyRecord candidate = IdempotencyRecord.claim(recordId(request), request.userId(),
                    request.scope(), request.key(), requestHash, now, now.plus(properties.ttl()));
            return repository.claim(candidate, now, now.minus(properties.staleClaimAfter()))
                    .flatMap(claim -> switch (claim) {
                        case ClaimResult.Acquired acquired -> run(acquired.record(), request, action);
                        case ClaimResult.Existing existing -> resolveExisting(existing.record(), request, requestHash);
                    });
        });
    }

    public String hash(String path, Object body) {
        String canonical = METHOD + path + LINE_BREAK + canonicalMapper.writeValueAsString(body);
        return sha256(canonical);
    }

    public String recordId(IdempotentRequest request) {
        return sha256(request.userId() + KEY_SEPARATOR + request.scope().name() + KEY_SEPARATOR + request.key());
    }

    public Mono<Integer> deleteExpired(int limit) {
        return repository.deleteExpired(clock.instant(), limit);
    }

    private Mono<IdempotentResult> run(IdempotencyRecord record, IdempotentRequest request,
                                       Supplier<Mono<IdempotentResult>> action) {
        return Mono.defer(action)
                .onErrorResume(error -> settleFailure(record, request, error).then(Mono.error(error)))
                .flatMap(result -> store(record, result.status(), responseMapper.writeValueAsString(result.body()),
                        result.resourceId()).thenReturn(result));
    }

    private Mono<IdempotentResult> resolveExisting(IdempotencyRecord record, IdempotentRequest request,
                                                   String requestHash) {
        if (!record.requestHash().equals(requestHash)) {
            return Mono.error(new IdempotencyKeyReusedException());
        }
        if (!record.isCompleted()) {
            return Mono.error(new IdempotencyRequestInProgressException());
        }
        metrics.idempotencyReplayed(request.scope().name());
        JsonNode body = responseMapper.readTree(record.responseBody());
        return Mono.just(IdempotentResult.replay(record.responseStatus(), body, record.resourceId()));
    }

    private Mono<Void> settleFailure(IdempotencyRecord record, IdempotentRequest request, Throwable error) {
        if (error instanceof ShopException shop && error instanceof FinalOutcome outcome && outcome.isFinal()) {
            return Mono.deferContextual(context -> store(record, shop.getStatus().value(),
                    responseMapper.writeValueAsString(problemBody(shop, request.path(), context)), null));
        }
        return repository.delete(record.id())
                .onErrorResume(deleteError -> {
                    log.atWarn().setMessage("Could not abandon idempotency claim")
                            .addKeyValue("recordId", record.id())
                            .setCause(deleteError)
                            .log();
                    return Mono.empty();
                });
    }

    private Mono<Void> store(IdempotencyRecord record, int status, String body, String resourceId) {
        return repository.complete(record.id(), status, body, resourceId, clock.instant())
                .onErrorResume(error -> {
                    log.atError().setMessage("Could not store idempotent response")
                            .addKeyValue("recordId", record.id())
                            .setCause(error)
                            .log();
                    return Mono.empty();
                });
    }

    private Map<String, Object> problemBody(ShopException error, String path, ContextView context) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put(TYPE, ProblemProperties.TYPE_BASE_URI + error.getCode().toLowerCase(Locale.ROOT).replace('_', '-'));
        body.put(TITLE, error.getTitle());
        body.put(STATUS, error.getStatus().value());
        body.put(DETAIL, error.getMessage());
        body.put(INSTANCE, path);
        body.put(ProblemProperties.CODE, error.getCode());
        body.putAll(error.getProperties());
        CorrelationId.from(context).ifPresent(id -> body.put(ProblemProperties.CORRELATION_ID, id));
        body.put(ProblemProperties.TIMESTAMP, clock.instant().toString());
        return body;
    }

    private static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance(HASH_ALGORITHM).digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(HASH_ALGORITHM + " is not available", exception);
        }
    }
}
