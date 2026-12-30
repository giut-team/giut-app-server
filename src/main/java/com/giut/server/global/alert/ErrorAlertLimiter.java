package com.giut.server.global.alert;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/** 같은 오류는 5분에 한 번, 전체는 5분에 10건까지만 알린다. 횟수는 이 서버의 메모리에만 있어 재시작하면 0이 된다. */
class ErrorAlertLimiter {
    private static final int MAX_ALERTS = 10;
    private static final Duration WINDOW = Duration.ofMinutes(5);

    private final Clock clock;
    private final Map<String, Instant> recentAlerts = new HashMap<>();
    // 지우지 않아도 되도록 키에는 오류 종류와 코드 위치, 정해진 문구처럼 가짓수가 한정된 값만 쓴다.
    private final Map<String, Integer> omittedCounts = new HashMap<>();

    ErrorAlertLimiter(Clock clock) {
        this.clock = clock;
    }

    /**
     * @param omittedCount 마지막으로 알린 뒤 생략한 같은 오류의 수
     * @param last         이 알림을 보내면 전체 한도가 차서 잠시 새 알림을 보내지 않는다
     */
    record Permit(int omittedCount, boolean last) {}

    /** @return 지금 알리면 안 되면 빈 값. 이때 생략한 횟수에 더한다. */
    synchronized Optional<Permit> tryAcquire(String errorKey) {
        Instant now = clock.instant();
        recentAlerts.values().removeIf(sentAt -> !now.isBefore(sentAt.plus(WINDOW)));
        if (recentAlerts.containsKey(errorKey) || recentAlerts.size() >= MAX_ALERTS) {
            omittedCounts.merge(errorKey, 1, Integer::sum);
            return Optional.empty();
        }
        recentAlerts.put(errorKey, now);
        Integer omittedCount = omittedCounts.remove(errorKey);
        return Optional.of(new Permit(omittedCount == null ? 0 : omittedCount, recentAlerts.size() == MAX_ALERTS));
    }
}
