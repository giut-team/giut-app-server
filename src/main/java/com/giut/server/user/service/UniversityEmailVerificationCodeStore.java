package com.giut.server.user.service;

import com.giut.server.global.exception.TooManyRequestsException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/** Process-local code lifecycle and verification lockout, serialized per account. */
@Component
public class UniversityEmailVerificationCodeStore {
    private static final Duration CODE_TTL = Duration.ofMinutes(5);
    private static final Duration FAILURE_WINDOW = Duration.ofMinutes(30);
    private static final Duration LOCKOUT = Duration.ofMinutes(30);
    private static final int MAX_FAILURES = 5;

    private final Map<Long, VerificationState> states = new ConcurrentHashMap<>();
    private final SecureRandom random = new SecureRandom();
    private final PasswordEncoder encoder;
    private final UniversityEmailSendRateLimiter sendRateLimiter;
    private final Clock clock;

    @Autowired
    public UniversityEmailVerificationCodeStore(PasswordEncoder encoder, UniversityEmailSendRateLimiter sendRateLimiter) {
        this(encoder, sendRateLimiter, Clock.systemDefaultZone());
    }

    UniversityEmailVerificationCodeStore(PasswordEncoder encoder, UniversityEmailSendRateLimiter sendRateLimiter, Clock clock) {
        this.encoder = encoder;
        this.sendRateLimiter = sendRateLimiter;
        this.clock = clock;
    }

    /**
     * 새 코드는 발송이 성공한 뒤에만 저장한다. 발송이 실패하면 먼저 받은 코드가 그대로 남는다.
     * 메일 서버를 기다리는 동안 회원별 잠금을 잡지 않도록 compute 밖에서 보낸다.
     */
    public LocalDateTime issue(Long memberId, String email, Consumer<String> sender) {
        states.compute(memberId, (id, previous) -> {
            VerificationState state = requireNotBlocked(previous, clock.instant());
            sendRateLimiter.acquire(memberId);
            return state;
        });
        String code = String.format("%06d", random.nextInt(1_000_000));
        sender.accept(code);

        Instant now = clock.instant();
        Instant expiresAt = now.plus(CODE_TTL);
        states.compute(memberId, (id, previous) -> {
            VerificationState state = requireNotBlocked(previous, now);
            state.codes.put(email, new StoredCode(encoder.encode(code), expiresAt));
            return state;
        });
        return LocalDateTime.ofInstant(expiresAt, clock.getZone());
    }

    public void verify(Long memberId, String email, String code) {
        AtomicReference<RuntimeException> failure = new AtomicReference<>(
                new IllegalArgumentException("인증코드 요청 내역이 없거나 만료되었습니다."));
        states.computeIfPresent(memberId, (id, state) -> {
            Instant now = clock.instant();
            state.prune(now);
            if (state.blockedUntil != null) {
                failure.set(blocked(now, state.blockedUntil));
            } else {
                StoredCode stored = state.codes.get(email);
                if (stored == null) {
                    failure.set(new IllegalArgumentException("인증코드 요청 내역이 없거나 만료되었습니다."));
                } else if (encoder.matches(code, stored.hash())) {
                    state.codes.remove(email);
                    failure.set(null);
                } else {
                    state.failures.addLast(now);
                    if (state.failures.size() >= MAX_FAILURES) {
                        state.blockedUntil = now.plus(LOCKOUT);
                        state.codes.clear();
                        failure.set(blocked(now, state.blockedUntil));
                    } else {
                        failure.set(new IllegalArgumentException("인증코드가 일치하지 않습니다."));
                    }
                }
            }
            return state;
        });
        // Throw outside compute so the fifth failure/lockout is retained even on HTTP/DB rollback.
        if (failure.get() != null) throw failure.get();
    }

    /** 학교 인증까지 끝난 뒤에만 부른다. 코드가 맞아도 인증하지 못했으면 오답 횟수를 남겨야 한다. */
    public void clearFailures(Long memberId) {
        states.computeIfPresent(memberId, (id, state) -> {
            state.failures.clear();
            return state;
        });
    }

    /** Revocation removes codes only; it must not reset an attacker's failure budget or lockout. */
    public void invalidateCodes(Long memberId) {
        states.computeIfPresent(memberId, (id, state) -> {
            state.codes.clear();
            return state;
        });
    }

    @Scheduled(initialDelay = 60_000, fixedDelay = 60_000)
    public void cleanupExpired() {
        states.keySet().forEach(memberId -> states.computeIfPresent(memberId, (id, state) -> {
            state.prune(clock.instant());
            return state.codes.isEmpty() && state.failures.isEmpty() && state.blockedUntil == null ? null : state;
        }));
    }

    private VerificationState requireNotBlocked(VerificationState previous, Instant now) {
        VerificationState state = previous == null ? new VerificationState() : previous;
        state.prune(now);
        if (state.blockedUntil != null) throw blocked(now, state.blockedUntil);
        return state;
    }

    private TooManyRequestsException blocked(Instant now, Instant until) {
        long seconds = Duration.between(now, until).plusNanos(999_999_999).getSeconds();
        return new TooManyRequestsException("인증코드 오답 횟수를 초과했습니다. 30분간 인증과 메일 발송이 제한됩니다.", seconds);
    }

    private record StoredCode(String hash, Instant expiresAt) {}

    private static final class VerificationState {
        private final Map<String, StoredCode> codes = new HashMap<>();
        private final Deque<Instant> failures = new ArrayDeque<>();
        private Instant blockedUntil;

        private void prune(Instant now) {
            codes.values().removeIf(code -> !now.isBefore(code.expiresAt()));
            while (!failures.isEmpty() && !failures.peekFirst().isAfter(now.minus(FAILURE_WINDOW))) failures.removeFirst();
            if (blockedUntil != null && !now.isBefore(blockedUntil)) {
                blockedUntil = null;
                failures.clear();
            }
        }
    }
}
