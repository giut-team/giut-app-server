package com.giut.server.upload.service;

import com.giut.server.global.exception.TooManyRequestsException;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class UploadRateLimiterTest {
    private final MutableClock clock = new MutableClock();
    private final UploadRateLimiter limiter = new UploadRateLimiter(clock);

    @Test
    void permitsThirtyAndRejectsNextUntilTwentyFourHoursAfterFirst() {
        limiter.acquire(1L);
        clock.advance(Duration.ofHours(8));
        acquire(1L, 29);

        expectBlocked(1L, Duration.ofHours(16).toSeconds());
    }

    @Test
    void blockedRequestsDoNotExtendBlockAndExactExpiryAllowsThirtyAgain() {
        acquire(1L, 30);
        expectBlocked(1L, 86_400);
        clock.advance(Duration.ofHours(23));
        expectBlocked(1L, 3_600);
        clock.advance(Duration.ofHours(1).minusMillis(1));
        expectBlocked(1L, 1);

        clock.advance(Duration.ofMillis(1));
        acquire(1L, 30);
        expectBlocked(1L, 86_400);
    }

    @Test
    void otherMembersHaveIndependentQuotas() {
        acquire(1L, 30);
        expectBlocked(1L, 86_400);

        acquire(2L, 30);
        expectBlocked(2L, 86_400);
    }

    @Test
    void nextRequestRemovesOnlyExpiredUsages() {
        limiter.acquire(1L);
        clock.advance(Duration.ofHours(1));
        acquire(2L, 30);
        clock.advance(Duration.ofHours(23));
        limiter.acquire(3L);

        var usages = (Map<?, ?>) ReflectionTestUtils.getField(limiter, "usages");
        assertThat(usages.containsKey(1L)).isFalse();
        assertThat(usages).hasSize(2);
        expectBlocked(2L, 3_600);
    }

    /** 한 번으로는 경쟁이 안 생길 수 있어 회원을 바꿔 가며 되풀이한다. */
    @Test
    void concurrentRequestsPermitExactlyThirty() throws Exception {
        int threads = 8;
        int requestsPerThread = 10;
        try (var executor = Executors.newFixedThreadPool(threads)) {
            for (long memberId = 1; memberId <= 200; memberId++) {
                long member = memberId;
                CyclicBarrier start = new CyclicBarrier(threads);
                var results = new ArrayList<Future<Integer>>();
                for (int i = 0; i < threads; i++) {
                    results.add(executor.submit(() -> {
                        start.await(5, TimeUnit.SECONDS);
                        int permitted = 0;
                        for (int request = 0; request < requestsPerThread; request++) {
                            try {
                                limiter.acquire(member);
                                permitted++;
                            } catch (TooManyRequestsException ignored) {
                                // 한도를 넘은 요청
                            }
                        }
                        return permitted;
                    }));
                }
                int permitted = 0;
                for (var result : results) permitted += result.get(5, TimeUnit.SECONDS);
                assertThat(permitted).isEqualTo(30);
            }
        }
    }

    private void acquire(Long memberId, int times) {
        for (int i = 0; i < times; i++) limiter.acquire(memberId);
    }

    private void expectBlocked(Long memberId, long retryAfterSeconds) {
        assertThatThrownBy(() -> limiter.acquire(memberId))
                .isInstanceOfSatisfying(TooManyRequestsException.class,
                        e -> assertThat(e.getRetryAfterSeconds()).isEqualTo(retryAfterSeconds));
    }

    private static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-12-25T01:00:00Z");
        void advance(Duration duration) { now = now.plus(duration); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(now, zone); }
        @Override public Instant instant() { return now; }
    }
}
