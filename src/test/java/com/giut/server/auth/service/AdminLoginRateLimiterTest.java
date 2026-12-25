package com.giut.server.auth.service;

import com.giut.server.global.exception.TooManyRequestsException;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AdminLoginRateLimiterTest {
    private static final String ADMIN = "admin@example.com";
    private static final String IP = "203.0.113.1";
    private static final String OTHER_IP = "203.0.113.2";

    private final MutableClock clock = new MutableClock();
    private final AdminLoginRateLimiter limiter = new AdminLoginRateLimiter(clock);

    @Test
    void sixthAttemptIsBlockedForThirtyMinutesAndBlockedAttemptsAreNotCounted() {
        failTimes(5, ADMIN, IP);
        assertBlocked(ADMIN, IP, 1800);

        clock.advance(Duration.ofMinutes(10));
        for (int i = 0; i < 20; i++) {
            assertBlocked(ADMIN, IP, 1200);
        }
        limiter.acquire("other@example.com", IP);

        clock.advance(Duration.ofMinutes(19).plusSeconds(59).plusMillis(500));
        assertBlocked(ADMIN, IP, 1);
        clock.advance(Duration.ofMillis(500));
        failTimes(5, ADMIN, IP);
        assertBlocked(ADMIN, IP, 1800);
    }

    @Test
    void failuresOlderThanThirtyMinutesAreForgotten() {
        failTimes(4, ADMIN, IP);
        clock.advance(Duration.ofMinutes(30));
        failTimes(5, ADMIN, IP);
        assertBlocked(ADMIN, IP, 1800);
    }

    @Test
    void spacedFailuresAreBlockedForThirtyMinutesFromTheLastOne() {
        limiter.acquire(ADMIN, IP);
        for (int i = 0; i < 4; i++) {
            clock.advance(Duration.ofMinutes(5));
            limiter.acquire(ADMIN, IP);
        }
        assertBlocked(ADMIN, IP, 1800);

        // 첫 실패부터 30분이 지난 시각이다. 마지막 실패(20분)부터 세므로 아직 20분이 남는다.
        clock.advance(Duration.ofMinutes(10));
        assertBlocked(ADMIN, IP, 1200);
        clock.advance(Duration.ofMinutes(20).minusSeconds(1));
        assertBlocked(ADMIN, IP, 1);
        clock.advance(Duration.ofSeconds(1));
        limiter.acquire(ADMIN, IP);
    }

    @Test
    void onlyFailuresOlderThanThirtyMinutesDropOut() {
        limiter.acquire(ADMIN, IP);
        clock.advance(Duration.ofMinutes(10));
        failTimes(3, ADMIN, IP);

        clock.advance(Duration.ofMinutes(20));
        failTimes(2, ADMIN, IP);
        assertBlocked(ADMIN, IP, 1800);
    }

    @Test
    void changingEmailsFromOneIpIsBlockedAfterTwentyFailures() {
        failWithDifferentEmails(20, IP);
        assertBlocked("one-more@example.com", IP, 1800);
        limiter.acquire("one-more@example.com", OTHER_IP);
    }

    @Test
    void blockedEmailCanStillLoginFromAnotherIp() {
        failTimes(5, ADMIN, IP);
        assertBlocked(ADMIN, IP, 1800);
        failTimes(5, ADMIN, OTHER_IP);
    }

    @Test
    void successClearsTheEmailButTakesBackOnlyOneIpFailure() {
        // 맞는 요청이 먼저 시작하고 끝나기 전에 4번 틀려도 호출 순서가 이와 같다.
        failTimes(4, ADMIN, IP);
        limiter.acquire(ADMIN, IP);
        limiter.succeed(ADMIN, IP);

        failTimes(5, ADMIN, IP);
        assertBlocked(ADMIN, IP, 1800);
        // IP에는 성공 전 4번과 성공 뒤 5번이 남아 있어 11번을 더하면 20번이 된다.
        failWithDifferentEmails(11, IP);
        assertBlocked("one-more@example.com", IP, 1800);
    }

    @Test
    void successKeepsOverlappingFailuresOfAnotherEmail() {
        limiter.acquire(ADMIN, IP);
        failTimes(4, "other@example.com", IP);
        limiter.succeed(ADMIN, IP);

        limiter.acquire("other@example.com", IP);
        assertBlocked("other@example.com", IP, 1800);
    }

    @Test
    void successOnTheTwentiethAttemptDoesNotBlockTheIp() {
        failWithDifferentEmails(19, IP);
        limiter.acquire(ADMIN, IP);
        limiter.succeed(ADMIN, IP);
        limiter.acquire(ADMIN, IP);
    }

    @Test
    void concurrentAttemptsPermitExactlyFive() throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(12)) {
            var results = new ArrayList<Future<Boolean>>();
            for (int i = 0; i < 12; i++) {
                results.add(executor.submit(() -> {
                    if (!start.await(5, TimeUnit.SECONDS)) throw new AssertionError("start timeout");
                    try {
                        limiter.acquire(ADMIN, IP);
                        return true;
                    } catch (TooManyRequestsException e) {
                        return false;
                    }
                }));
            }
            start.countDown();
            int permitted = 0;
            for (var result : results) if (result.get(5, TimeUnit.SECONDS)) permitted++;
            assertThat(permitted).isEqualTo(5);
        }
    }

    @Test
    void concurrentSuccessesLeaveOnlyTheFailuresInTheIpCount() throws Exception {
        int requests = 20;
        int failures = 10;
        CyclicBarrier start = new CyclicBarrier(requests);
        try (var executor = Executors.newFixedThreadPool(requests)) {
            // 한 번으로는 요청이 겹치지 않을 수 있어 IP를 바꿔 가며 되풀이한다.
            for (int round = 0; round < 1000; round++) {
                String ip = "ip-" + round;
                var results = new ArrayList<Future<?>>();
                for (int i = 0; i < requests; i++) {
                    String email = "user" + i + "@example.com";
                    boolean fails = i < failures;
                    results.add(executor.submit(() -> {
                        start.await(5, TimeUnit.SECONDS);
                        limiter.acquire(email, ip);
                        if (!fails) limiter.succeed(email, ip);
                        return null;
                    }));
                }
                for (var result : results) result.get(5, TimeUnit.SECONDS);

                failWithDifferentEmails(20 - failures, ip);
                assertBlocked("one-more@example.com", ip, 1800);
            }
        }
    }

    private void failTimes(int times, String email, String clientIp) {
        for (int i = 0; i < times; i++) limiter.acquire(email, clientIp);
    }

    private void failWithDifferentEmails(int count, String clientIp) {
        for (int i = 0; i < count; i++) limiter.acquire("guess" + i + "@example.com", clientIp);
    }

    private void assertBlocked(String email, String clientIp, long retryAfterSeconds) {
        assertThatThrownBy(() -> limiter.acquire(email, clientIp))
                .isInstanceOfSatisfying(TooManyRequestsException.class,
                        e -> assertThat(e.getRetryAfterSeconds()).isEqualTo(retryAfterSeconds));
    }

    private static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-12-25T00:00:00Z");
        void advance(Duration duration) { now = now.plus(duration); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(now, zone); }
        @Override public Instant instant() { return now; }
    }
}
