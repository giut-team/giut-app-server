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
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/** Process-local code lifecycle and verification lockout, serialized per account and per university email. */
@Component
public class UniversityEmailVerificationCodeStore {
    private static final Duration CODE_TTL = Duration.ofMinutes(5);
    private static final Duration FAILURE_WINDOW = Duration.ofMinutes(30);
    private static final Duration LOCKOUT = Duration.ofMinutes(30);
    private static final int MAX_FAILURES = 5;

    private final Map<Long, VerificationState> states = new ConcurrentHashMap<>();
    /** 소셜 계정을 여러 개 만들어 한 학교 이메일의 코드를 계속 맞혀 보는 것을 막는다. 항상 states를 잠근 안에서만 잠근다. */
    private final Map<String, FailureLimit> emailFailures = new ConcurrentHashMap<>();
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
            VerificationState state = requireNotBlocked(previous, email, clock.instant());
            sendRateLimiter.acquire(memberId, emailKey(email));
            return state;
        });
        String code = String.format("%06d", random.nextInt(1_000_000));
        sender.accept(code);

        Instant now = clock.instant();
        Instant expiresAt = now.plus(CODE_TTL);
        states.compute(memberId, (id, previous) -> {
            VerificationState state = requireNotBlocked(previous, email, now);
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
            emailFailures.compute(emailKey(email), (key, previous) -> {
                FailureLimit emailLimit = previous == null ? new FailureLimit() : previous;
                emailLimit.prune(now);
                failure.set(check(state, emailLimit, email, code, now));
                return emailLimit.isEmpty() ? null : emailLimit;
            });
            return state;
        });
        // Throw outside compute so the fifth failure/lockout is retained even on HTTP/DB rollback.
        if (failure.get() != null) throw failure.get();
    }

    /** @return 코드가 맞으면 null, 아니면 던질 예외 */
    private RuntimeException check(VerificationState state, FailureLimit emailLimit, String email, String code, Instant now) {
        if (state.failures.isBlocked(now)) return blocked(now, state.failures.blockedUntil);
        if (emailLimit.isBlocked(now)) return blocked(now, emailLimit.blockedUntil);
        StoredCode stored = state.codes.get(email);
        if (stored == null) return new IllegalArgumentException("인증코드 요청 내역이 없거나 만료되었습니다.");
        if (encoder.matches(code, stored.hash())) {
            state.codes.remove(email);
            emailLimit.clear();
            return null;
        }
        state.failures.record(now);
        emailLimit.record(now);
        if (state.failures.isBlocked(now)) {
            state.codes.clear();
            return blocked(now, state.failures.blockedUntil);
        }
        if (emailLimit.isBlocked(now)) return blocked(now, emailLimit.blockedUntil);
        return new IllegalArgumentException("인증코드가 일치하지 않습니다.");
    }

    /** 코드는 맞았지만 이미 쓰인 이메일일 때, 그 이메일의 계정에 연결할 수 있게 확인한 사실을 5분 동안 남긴다. */
    public void allowLink(Long memberId, Long existingUserId, String email) {
        states.compute(memberId, (id, previous) -> {
            VerificationState state = previous == null ? new VerificationState() : previous;
            state.linkable = new LinkableAccount(existingUserId, email, clock.instant().plus(CODE_TTL));
            return state;
        });
    }

    public LinkableAccount requireLinkableAccount(Long memberId) {
        AtomicReference<LinkableAccount> linkable = new AtomicReference<>();
        states.computeIfPresent(memberId, (id, state) -> {
            state.prune(clock.instant());
            linkable.set(state.linkable);
            return state;
        });
        if (linkable.get() == null) {
            throw new IllegalArgumentException("학교 이메일을 확인한 내역이 없거나 만료되었습니다. 인증코드를 다시 받아 주세요.");
        }
        return linkable.get();
    }

    /** 학교 인증까지 끝난 뒤에만 부른다. 코드가 맞아도 인증하지 못했으면 오답 횟수를 남겨야 한다. */
    public void clearFailures(Long memberId) {
        states.computeIfPresent(memberId, (id, state) -> {
            state.failures.clear();
            return state;
        });
    }

    /** Revocation removes codes and link approval only; it must not reset an attacker's failure budget or lockout. */
    public void invalidateCodes(Long memberId) {
        states.computeIfPresent(memberId, (id, state) -> {
            state.codes.clear();
            state.linkable = null;
            return state;
        });
    }

    @Scheduled(initialDelay = 60_000, fixedDelay = 60_000)
    public void cleanupExpired() {
        states.keySet().forEach(memberId -> states.computeIfPresent(memberId, (id, state) -> {
            state.prune(clock.instant());
            return state.codes.isEmpty() && state.failures.isEmpty() && state.linkable == null ? null : state;
        }));
        emailFailures.keySet().forEach(email -> emailFailures.computeIfPresent(email, (key, limit) -> {
            limit.prune(clock.instant());
            return limit.isEmpty() ? null : limit;
        }));
    }

    /** 회원과 학교 이메일 중 하나라도 차단됐으면 거절한다. */
    private VerificationState requireNotBlocked(VerificationState previous, String email, Instant now) {
        VerificationState state = previous == null ? new VerificationState() : previous;
        state.prune(now);
        requireNotBlocked(state.failures, now);
        emailFailures.computeIfPresent(emailKey(email), (key, limit) -> {
            requireNotBlocked(limit, now);
            return limit;
        });
        return state;
    }

    private void requireNotBlocked(FailureLimit limit, Instant now) {
        if (limit.isBlocked(now)) throw blocked(now, limit.blockedUntil);
    }

    /** 대소문자를 바꾸거나 같은 메일함으로 갈 수 있는 +별칭을 붙여 횟수를 늘리지 못하게 한다. */
    private static String emailKey(String email) {
        return email.toLowerCase(Locale.ROOT).replaceFirst("\\+[^@]*", "");
    }

    private TooManyRequestsException blocked(Instant now, Instant until) {
        long seconds = Duration.between(now, until).plusNanos(999_999_999).getSeconds();
        return new TooManyRequestsException("인증코드 오답 횟수를 초과했습니다. 30분간 인증과 메일 발송이 제한됩니다.", seconds);
    }

    /** 인증번호를 확인한 학교 이메일과, 그때 그 이메일로 인증돼 있던 회원 */
    public record LinkableAccount(Long userId, String universityEmail, Instant expiresAt) {}
    private record StoredCode(String hash, Instant expiresAt) {}

    private static final class VerificationState {
        private final Map<String, StoredCode> codes = new HashMap<>();
        private final FailureLimit failures = new FailureLimit();
        private LinkableAccount linkable;

        private void prune(Instant now) {
            codes.values().removeIf(code -> !now.isBefore(code.expiresAt()));
            if (linkable != null && !now.isBefore(linkable.expiresAt())) linkable = null;
            failures.prune(now);
        }
    }

    /** 최근 30분 동안 오답이 5회 쌓이면 30분간 막는다. */
    private static final class FailureLimit {
        private final Deque<Instant> failures = new ArrayDeque<>();
        private Instant blockedUntil;

        private boolean isBlocked(Instant now) {
            return blockedUntil != null && now.isBefore(blockedUntil);
        }

        private void record(Instant now) {
            failures.addLast(now);
            if (failures.size() >= MAX_FAILURES) blockedUntil = now.plus(LOCKOUT);
        }

        private void clear() {
            failures.clear();
        }

        private boolean isEmpty() {
            return failures.isEmpty() && blockedUntil == null;
        }

        private void prune(Instant now) {
            while (!failures.isEmpty() && !failures.peekFirst().isAfter(now.minus(FAILURE_WINDOW))) failures.removeFirst();
            if (blockedUntil != null && !now.isBefore(blockedUntil)) {
                blockedUntil = null;
                failures.clear();
            }
        }
    }
}
