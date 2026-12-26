package com.giut.server.user.service;

import com.giut.server.global.exception.TooManyRequestsException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class UniversityEmailSendRateLimiterTest {
    private static final String SHARED_EMAIL = "minsu@uos.ac.kr";
    private final MutableClock clock = new MutableClock();
    private final UniversityEmailSendRateLimiter limiter = new UniversityEmailSendRateLimiter(clock);

    @Test
    void permitsFiveSendsAndSixthStartsThirtyMinuteBlock() {
        sendFive(1L);
        assertThatThrownBy(() -> acquire(1L))
                .isInstanceOfSatisfying(TooManyRequestsException.class,
                        e -> assertThat(e.getRetryAfterSeconds()).isEqualTo(1800));
    }

    @Test
    void rollingWindowExpiresEachSendAtItsOwnThirtyMinuteBoundary() {
        acquire(1L);
        clock.advance(Duration.ofMinutes(10));
        for (int i = 0; i < 4; i++) acquire(1L);
        clock.advance(Duration.ofMinutes(20));
        assertThatCode(() -> acquire(1L)).doesNotThrowAnyException();
        assertThatThrownBy(() -> acquire(1L)).isInstanceOf(TooManyRequestsException.class);
    }

    @Test
    void repeatedBlockedRequestsDoNotExtendBlockAndExactExpiryAllowsFiveAgain() {
        sendFive(1L);
        assertThatThrownBy(() -> acquire(1L)).isInstanceOf(TooManyRequestsException.class);
        clock.advance(Duration.ofMinutes(29).plusSeconds(59).plusMillis(500));
        assertThatThrownBy(() -> acquire(1L))
                .isInstanceOfSatisfying(TooManyRequestsException.class,
                        e -> assertThat(e.getRetryAfterSeconds()).isEqualTo(1));
        clock.advance(Duration.ofMillis(500));
        sendFive(1L);
        assertThatThrownBy(() -> acquire(1L)).isInstanceOf(TooManyRequestsException.class);
    }

    @Test
    void blockStartsOnExcessRequestNotOnFifthSend() {
        sendFive(1L);
        clock.advance(Duration.ofMinutes(20));
        assertThatThrownBy(() -> acquire(1L)).isInstanceOf(TooManyRequestsException.class);
        clock.advance(Duration.ofMinutes(10));
        assertThatThrownBy(() -> acquire(1L))
                .isInstanceOfSatisfying(TooManyRequestsException.class,
                        e -> assertThat(e.getRetryAfterSeconds()).isEqualTo(1200));
    }

    @Test
    void unusedQuotaExpiresWithoutStartingBlock() {
        sendFive(1L);
        clock.advance(Duration.ofMinutes(30));
        sendFive(1L);
    }

    @Test
    void otherAccountsHaveIndependentQuotas() {
        sendFive(1L);
        assertThatThrownBy(() -> acquire(1L)).isInstanceOf(TooManyRequestsException.class);
        sendFive(2L);
    }

    @Test
    void severalMembersShareTenSendsPerEmailAndBlockEndsAfterExactlyThirtyMinutes() {
        for (long memberId = 1; memberId <= 2; memberId++) sendFive(memberId, SHARED_EMAIL);
        assertBlocked(3L, SHARED_EMAIL, 1800);
        assertThatCode(() -> acquire(3L)).doesNotThrowAnyException();

        clock.advance(Duration.ofMinutes(29).plusSeconds(59).plusMillis(500));
        assertBlocked(4L, SHARED_EMAIL, 1);
        clock.advance(Duration.ofMillis(500));
        for (long memberId = 1; memberId <= 2; memberId++) sendFive(memberId, SHARED_EMAIL);
        assertBlocked(3L, SHARED_EMAIL, 1800);
    }

    @Test
    void requestRejectedByOneLimitDoesNotCountTowardTheOther() {
        sendFive(1L, SHARED_EMAIL);
        for (int i = 0; i < 6; i++) assertBlocked(1L, SHARED_EMAIL, 1800);
        sendFive(2L, SHARED_EMAIL);

        for (int i = 0; i < 6; i++) assertBlocked(3L, SHARED_EMAIL, 1800);
        sendFive(3L);
    }

    @Test
    void cleanupRemovesEmptyHistoriesLeftByRejectedRequests() {
        for (long memberId = 1; memberId <= 2; memberId++) sendFive(memberId, SHARED_EMAIL);
        assertBlocked(1L, "unsent@uos.ac.kr", 1800);
        assertBlocked(3L, SHARED_EMAIL, 1800);
        assertThat(histories("emails").containsKey("unsent@uos.ac.kr")).isTrue();
        assertThat(histories("members").containsKey(3L)).isTrue();

        clock.advance(Duration.ofMinutes(1));
        acquire(4L);

        assertThat(histories("emails").containsKey("unsent@uos.ac.kr")).isFalse();
        assertThat(histories("members").containsKey(3L)).isFalse();
        assertBlocked(3L, SHARED_EMAIL, 1740);
    }

    @ParameterizedTest(name = "회원 {0}명이 같은 이메일로 동시에 12번 보내면 {1}통")
    @CsvSource({"1, 5", "12, 10"})
    void concurrentRequestsPermitExactlyTheLimit(int accounts, int expected) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(12)) {
            var results = new ArrayList<Future<Boolean>>();
            for (int i = 0; i < 12; i++) {
                long memberId = i % accounts + 1;
                results.add(executor.submit(() -> {
                    if (!start.await(5, TimeUnit.SECONDS)) throw new AssertionError("start timeout");
                    try {
                        limiter.acquire(memberId, SHARED_EMAIL);
                        return true;
                    } catch (TooManyRequestsException e) {
                        return false;
                    }
                }));
            }
            start.countDown();
            int permitted = 0;
            for (var result : results) if (result.get(5, TimeUnit.SECONDS)) permitted++;
            assertThat(permitted).isEqualTo(expected);
        }
    }

    @Test
    void nextRequestCleansExpiredHistoriesWithoutDroppingLiveBlock() {
        sendFive(1L);
        acquire(2L);
        clock.advance(Duration.ofMinutes(20));
        assertThatThrownBy(() -> acquire(1L)).isInstanceOf(TooManyRequestsException.class);
        clock.advance(Duration.ofMinutes(10));
        acquire(3L);
        var histories = histories("members");
        assertThat(histories.keySet()).hasSize(2);
        assertThat(histories.containsKey(1L)).isTrue();
        assertThat(histories.containsKey(2L)).isFalse();
        clock.advance(Duration.ofMinutes(20));
        acquire(4L);
        assertThat(histories.containsKey(1L)).isFalse();
    }

    private void acquire(Long memberId) {
        limiter.acquire(memberId, "member" + memberId + "@uos.ac.kr");
    }

    private void sendFive(Long memberId) {
        for (int i = 0; i < 5; i++) acquire(memberId);
    }

    private void sendFive(Long memberId, String email) {
        for (int i = 0; i < 5; i++) limiter.acquire(memberId, email);
    }

    private void assertBlocked(Long memberId, String email, long retryAfterSeconds) {
        assertThatThrownBy(() -> limiter.acquire(memberId, email))
                .isInstanceOfSatisfying(TooManyRequestsException.class,
                        e -> assertThat(e.getRetryAfterSeconds()).isEqualTo(retryAfterSeconds));
    }

    private Map<?, ?> histories(String field) {
        return (Map<?, ?>) ReflectionTestUtils.getField(limiter, field);
    }

    private static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-10-27T00:00:00Z");
        void advance(Duration duration) { now = now.plus(duration); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(now, zone); }
        @Override public Instant instant() { return now; }
    }
}
