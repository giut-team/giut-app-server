package com.giut.server.upload.service;

import com.giut.server.global.exception.TooManyRequestsException;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

/** 회원마다 업로드 URL을 24시간에 30번까지 발급한다. 횟수는 이 서버의 메모리에만 있어 재시작하면 0이 된다. */
@Component
public class UploadRateLimiter {
    private static final int MAX_UPLOADS = 30;
    private static final Duration WINDOW = Duration.ofHours(24);

    private final Clock clock;
    private final Map<Long, Usage> usages = new HashMap<>();

    public UploadRateLimiter() {
        this(Clock.systemUTC());
    }

    UploadRateLimiter(Clock clock) {
        this.clock = clock;
    }

    /** @throws TooManyRequestsException 첫 발급부터 24시간 안에 이미 30번 발급한 경우. 거절한 요청은 세지 않는다. */
    public synchronized void acquire(Long memberId) {
        Instant now = clock.instant();
        usages.values().removeIf(usage -> !now.isBefore(usage.resetAt()));

        Usage usage = usages.getOrDefault(memberId, new Usage(0, now.plus(WINDOW)));
        if (usage.count() >= MAX_UPLOADS) {
            long retryAfterSeconds = Duration.between(now, usage.resetAt()).plusNanos(999_999_999).getSeconds();
            throw new TooManyRequestsException(
                    "사진은 24시간에 30장까지 올릴 수 있습니다. 나중에 다시 시도해 주세요.", retryAfterSeconds);
        }
        usages.put(memberId, new Usage(usage.count() + 1, usage.resetAt()));
    }

    private record Usage(int count, Instant resetAt) {}
}
