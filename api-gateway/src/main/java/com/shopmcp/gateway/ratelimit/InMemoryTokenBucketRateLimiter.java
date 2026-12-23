package com.shopmcp.gateway.ratelimit;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import java.time.Duration;
import java.util.function.LongSupplier;

public class InMemoryTokenBucketRateLimiter {

    private static final Duration IDLE_EXPIRY = Duration.ofMinutes(10);
    private static final long MAX_TRACKED_KEYS = 100_000;

    private final int capacityPerMinute;
    private final LongSupplier clock;
    private final Cache<String, TokenBucket> buckets;

    public InMemoryTokenBucketRateLimiter(int capacityPerMinute) {
        this(capacityPerMinute, System::nanoTime);
    }

    public InMemoryTokenBucketRateLimiter(int capacityPerMinute, LongSupplier clock) {
        this.capacityPerMinute = capacityPerMinute;
        this.clock = clock;
        this.buckets = Caffeine.newBuilder()
                .expireAfterAccess(IDLE_EXPIRY)
                .maximumSize(MAX_TRACKED_KEYS)
                .build();
    }

    public RateLimitDecision tryAcquire(String key) {
        long now = clock.getAsLong();
        TokenBucket bucket = buckets.get(key, ignored -> new TokenBucket(capacityPerMinute, now));
        if (bucket.tryConsume(now)) {
            return RateLimitDecision.permit();
        }
        return RateLimitDecision.reject(bucket.secondsUntilNextToken(now));
    }
}
