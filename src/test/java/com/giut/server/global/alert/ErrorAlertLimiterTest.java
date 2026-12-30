package com.giut.server.global.alert;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class ErrorAlertLimiterTest {
    private static final Duration WINDOW = Duration.ofMinutes(5);

    private final MutableClock clock = new MutableClock();
    private final ErrorAlertLimiter limiter = new ErrorAlertLimiter(clock);

    @Test
    void allowsConcurrentSameErrorOnceAndCountsEveryOmission() throws Exception {
        int threadCount = 16;
        int callsPerThread = 1_000;
        CountDownLatch start = new CountDownLatch(1);
        int permitCount = 0;

        try (ExecutorService executor = Executors.newFixedThreadPool(threadCount)) {
            List<Future<Integer>> results = new ArrayList<>();
            for (int thread = 0; thread < threadCount; thread++) {
                results.add(executor.submit(() -> {
                    start.await();
                    int permits = 0;
                    for (int call = 0; call < callsPerThread; call++) {
                        if (limiter.tryAcquire("same").isPresent()) {
                            permits++;
                        }
                    }
                    return permits;
                }));
            }
            start.countDown();
            for (Future<Integer> result : results) {
                permitCount += result.get(10, TimeUnit.SECONDS);
            }
        }

        assertThat(permitCount).isEqualTo(1);
        clock.advance(WINDOW);
        assertThat(limiter.tryAcquire("same"))
                .contains(new ErrorAlertLimiter.Permit(threadCount * callsPerThread - 1, false));
    }

    @Test
    void allowsOtherErrorsImmediatelyAndSameErrorAfterFiveMinutesWithResetCount() {
        assertThat(limiter.tryAcquire("same")).contains(new ErrorAlertLimiter.Permit(0, false));
        assertThat(limiter.tryAcquire("same")).isEmpty();
        assertThat(limiter.tryAcquire("other")).contains(new ErrorAlertLimiter.Permit(0, false));

        clock.advance(WINDOW.minusMillis(1));
        assertThat(limiter.tryAcquire("same")).isEmpty();

        clock.advance(Duration.ofMillis(1));
        assertThat(limiter.tryAcquire("same")).contains(new ErrorAlertLimiter.Permit(2, false));

        clock.advance(WINDOW);
        assertThat(limiter.tryAcquire("same")).contains(new ErrorAlertLimiter.Permit(0, false));
    }

    @Test
    void allowsTenDifferentErrorsPerFiveMinutesAndMarksTheTenthAsLast() {
        for (int number = 1; number <= 10; number++) {
            assertThat(limiter.tryAcquire("error-" + number))
                    .contains(new ErrorAlertLimiter.Permit(0, number == 10));
        }
        assertThat(limiter.tryAcquire("error-11")).isEmpty();

        clock.advance(WINDOW);
        assertThat(limiter.tryAcquire("error-11")).contains(new ErrorAlertLimiter.Permit(1, false));
    }

    private static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-12-30T00:00:00Z");

        void advance(Duration duration) { now = now.plus(duration); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(now, zone); }
        @Override public Instant instant() { return now; }
    }
}
