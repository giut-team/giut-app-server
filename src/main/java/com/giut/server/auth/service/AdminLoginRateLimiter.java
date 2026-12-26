package com.giut.server.auth.service;

import com.giut.server.global.exception.TooManyRequestsException;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;

/**
 * 관리자 로그인 실패 횟수를 서버 메모리에서 센다. 서버를 다시 시작하면 초기화된다.
 * 이메일만으로 세면 남이 일부러 틀려 관리자를 잠글 수 있으므로 접속 IP마다 따로 센다.
 */
@Component
public class AdminLoginRateLimiter {
    private static final int MAX_FAILURES_PER_ACCOUNT = 5;
    private static final int MAX_FAILURES_PER_IP = 20;
    private static final Duration WINDOW = Duration.ofMinutes(30);
    private static final Duration BLOCK = Duration.ofMinutes(30);
    private static final Duration CLEANUP_INTERVAL = Duration.ofMinutes(1);

    private final Clock clock;
    private final Map<AccountKey, FailureHistory> accounts = new HashMap<>();
    private final Map<String, FailureHistory> ips = new HashMap<>();
    private Instant nextCleanupAt = Instant.MIN;

    public AdminLoginRateLimiter() {
        this(Clock.systemUTC());
    }

    AdminLoginRateLimiter(Clock clock) {
        this.clock = clock;
    }

    /**
     * 비밀번호를 비교하기 전에 실패 한 번을 미리 센다. 비교한 뒤에 세면 동시에 보낸 요청이 모두 제한을 통과한다.
     *
     * @throws TooManyRequestsException 이미 차단된 경우. 이 요청은 세지 않아 차단 시간이 늘어나지 않는다.
     */
    public synchronized void acquire(String email, String clientIp) {
        Instant now = clock.instant();
        cleanUpExpired(now);

        FailureHistory ip = ips.computeIfAbsent(clientIp, key -> new FailureHistory(MAX_FAILURES_PER_IP));
        ip.requireNotBlocked(now);
        FailureHistory account = accounts.computeIfAbsent(
                new AccountKey(email, clientIp), key -> new FailureHistory(MAX_FAILURES_PER_ACCOUNT));
        account.requireNotBlocked(now);

        ip.record(now);
        account.record(now);
    }

    /** 비밀번호가 맞으면 미리 센 실패를 되돌리고, 이 IP에서 이 이메일로 틀린 횟수를 지운다. */
    public synchronized void succeed(String email, String clientIp) {
        accounts.remove(new AccountKey(email, clientIp));
        FailureHistory ip = ips.get(clientIp);
        if (ip != null) {
            ip.cancelLast();
        }
    }

    private void cleanUpExpired(Instant now) {
        if (now.isBefore(nextCleanupAt)) {
            return;
        }
        accounts.values().removeIf(history -> history.isExpired(now));
        ips.values().removeIf(history -> history.isExpired(now));
        nextCleanupAt = now.plus(CLEANUP_INTERVAL);
    }

    private record AccountKey(String email, String clientIp) {}

    /** 최근 30분 동안의 실패 시각. 정한 횟수가 쌓이면 마지막 실패부터 30분간 막는다. */
    private static final class FailureHistory {
        private final int maxFailures;
        private final Deque<Instant> failures = new ArrayDeque<>();

        private FailureHistory(int maxFailures) {
            this.maxFailures = maxFailures;
        }

        private void requireNotBlocked(Instant now) {
            if (failures.size() < maxFailures) {
                return;
            }
            Instant blockedUntil = failures.getLast().plus(BLOCK);
            if (now.isBefore(blockedUntil)) {
                long retryAfterSeconds = Duration.between(now, blockedUntil).plusNanos(999_999_999).getSeconds();
                throw new TooManyRequestsException(
                        "로그인 시도 횟수를 초과했습니다. 잠시 후 다시 시도해 주세요.", retryAfterSeconds);
            }
            failures.clear();
        }

        private void record(Instant now) {
            Instant cutoff = now.minus(WINDOW);
            while (!failures.isEmpty() && !failures.peekFirst().isAfter(cutoff)) {
                failures.removeFirst();
            }
            failures.addLast(now);
        }

        private void cancelLast() {
            failures.pollLast();
        }

        private boolean isExpired(Instant now) {
            Duration keep = failures.size() < maxFailures ? WINDOW : BLOCK;
            return failures.isEmpty() || !now.isBefore(failures.getLast().plus(keep));
        }
    }
}
