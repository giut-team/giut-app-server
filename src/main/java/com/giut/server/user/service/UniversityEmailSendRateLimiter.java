package com.giut.server.user.service;

import com.giut.server.global.exception.TooManyRequestsException;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;

/** Process-local quota per account and per recipient address, just like the current verification-code storage. */
@Component
public class UniversityEmailSendRateLimiter {
    private static final int MAX_SENDS_PER_MEMBER = 5;
    /** 계정을 바꿔 가며 한 주소로 계속 보내는 것을 막는다. 회원 제한보다 커야 계정 하나로 남의 주소를 막지 못한다. */
    private static final int MAX_SENDS_PER_EMAIL = 10;
    private static final Duration WINDOW = Duration.ofMinutes(30);
    private static final Duration BLOCK = Duration.ofMinutes(30);
    private static final Duration CLEANUP_INTERVAL = Duration.ofMinutes(1);

    private final Clock clock;
    private final Map<Long, SendHistory> members = new HashMap<>();
    private final Map<String, SendHistory> emails = new HashMap<>();
    private Instant nextCleanupAt = Instant.MIN;

    public UniversityEmailSendRateLimiter() {
        this(Clock.systemUTC());
    }

    UniversityEmailSendRateLimiter(Clock clock) {
        this.clock = clock;
    }

    // Reserve before hashing/SMTP; concurrent requests share the same slots.
    // Failed delivery attempts still consume a slot to avoid unbounded SMTP retries.
    public synchronized void acquire(Long memberId, String email) {
        Instant now = clock.instant();
        if (!now.isBefore(nextCleanupAt)) {
            members.values().removeIf(history -> history.isExpired(now));
            emails.values().removeIf(history -> history.isExpired(now));
            nextCleanupAt = now.plus(CLEANUP_INTERVAL);
        }

        SendHistory member = members.computeIfAbsent(memberId, ignored -> new SendHistory());
        SendHistory recipient = emails.computeIfAbsent(email, ignored -> new SendHistory());
        requireAvailable(member, MAX_SENDS_PER_MEMBER, now);
        requireAvailable(recipient, MAX_SENDS_PER_EMAIL, now);
        member.sends.addLast(now);
        recipient.sends.addLast(now);
    }

    private void requireAvailable(SendHistory history, int maxSends, Instant now) {
        if (history.blockedUntil != null) {
            if (now.isBefore(history.blockedUntil)) {
                throw blocked(now, history.blockedUntil);
            }
            history.blockedUntil = null;
            history.sends.clear();
        }

        Instant cutoff = now.minus(WINDOW);
        while (!history.sends.isEmpty() && !history.sends.peekFirst().isAfter(cutoff)) {
            history.sends.removeFirst();
        }
        if (history.sends.size() >= maxSends) {
            history.blockedUntil = now.plus(BLOCK);
            throw blocked(now, history.blockedUntil);
        }
    }

    private TooManyRequestsException blocked(Instant now, Instant blockedUntil) {
        long retryAfterSeconds = Duration.between(now, blockedUntil).plusNanos(999_999_999).getSeconds();
        return new TooManyRequestsException(
                "학교 인증 메일 발송 횟수를 초과했습니다. 잠시 후 다시 요청해 주세요.", retryAfterSeconds);
    }

    private static final class SendHistory {
        private final Deque<Instant> sends = new ArrayDeque<>();
        private Instant blockedUntil;

        private boolean isExpired(Instant now) {
            if (blockedUntil != null) {
                return !now.isBefore(blockedUntil);
            }
            return sends.isEmpty() || !now.isBefore(sends.getLast().plus(WINDOW));
        }
    }
}
