package com.shopmcp.gateway.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class TokenBucketTest {

    private static final long ONE_SECOND = 1_000_000_000L;

    @Test
    void refillsOverTime() {
        AtomicLong clock = new AtomicLong();
        InMemoryTokenBucketRateLimiter limiter = new InMemoryTokenBucketRateLimiter(60, clock::get);

        for (int request = 0; request < 60; request++) {
            assertThat(limiter.tryAcquire("ip:1").allowed()).isTrue();
        }
        RateLimitDecision denied = limiter.tryAcquire("ip:1");
        assertThat(denied.allowed()).isFalse();
        assertThat(denied.retryAfterSeconds()).isEqualTo(1);

        clock.addAndGet(ONE_SECOND);
        assertThat(limiter.tryAcquire("ip:1").allowed()).isTrue();
        assertThat(limiter.tryAcquire("ip:2").allowed()).isTrue();
    }
}
