package com.giut.server.global.alert;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.servlet.HandlerMapping;

import reactor.core.publisher.Mono;

@Service
public class DiscordAlertService {

    private static final Logger logger = LoggerFactory.getLogger(DiscordAlertService.class);
    private static final long ALERT_COOLDOWN_MILLIS = Duration.ofMinutes(5).toMillis();
    private static final long TEST_ALERT_COOLDOWN_MILLIS = Duration.ofSeconds(30).toMillis();
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(3);

    private final WebClient webClient;
    private final String webhookUrl;
    private final String environment;
    private final AtomicLong lastAlertAtMillis = new AtomicLong();
    private final AtomicLong lastTestAlertAtMillis = new AtomicLong();
    private final AtomicInteger suppressedAlertCount = new AtomicInteger();

    public enum TestAlertResult {
        SENT,
        NOT_CONFIGURED,
        RATE_LIMITED,
        FAILED
    }

    public DiscordAlertService(
            WebClient webClient,
            @Value("${DISCORD_ALERT_WEBHOOK_URL:}") String webhookUrl,
            @Value("${APP_ENVIRONMENT:unknown}") String environment) {
        this.webClient = webClient;
        this.webhookUrl = webhookUrl;
        this.environment = environment;
    }

    public void notifyServerError(HttpServletRequest request, Exception exception) {
        if (webhookUrl == null || webhookUrl.isBlank()) {
            return;
        }

        long now = System.currentTimeMillis();
        if (!claimAlertSlot(now)) {
            suppressedAlertCount.incrementAndGet();
            return;
        }

        int suppressedCount = suppressedAlertCount.getAndSet(0);
        String route = bestMatchingRoute(request);
        sendAlert("서버 오류 알림", "🚨 **기웃 서버 오류 알림**", "시각(UTC): " + Instant.now()
                + "\nHTTP: " + request.getMethod() + " " + route
                + "\n오류 종류: " + exception.getClass().getSimpleName()
                + (suppressedCount > 0 ? "\n최근 5분 동안의 추가 서버 오류 " + suppressedCount + "건은 묶어서 생략했습니다." : ""));
    }

    /** 부르는 쪽이 정한 문구를 서버 오류 알림과 같은 채널로 보낸다. 전송 간격은 제한하지 않는다. */
    public void sendAlert(String alertName, String title, String body) {
        if (webhookUrl == null || webhookUrl.isBlank()) {
            return;
        }

        Map<String, Object> payload = Map.of(
                "content", title + "\n환경: " + environment + "\n" + body,
                "allowed_mentions", Map.of("parse", List.of()));

        try {
            webClient.post()
                    .uri(webhookUrl)
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(payload)
                    .retrieve()
                    .toBodilessEntity()
                    .timeout(REQUEST_TIMEOUT)
                    .doOnError(error -> logger.warn("Discord {} 전송 실패 ({})", alertName,
                            error.getClass().getSimpleName()))
                    .onErrorResume(error -> Mono.empty())
                    .subscribe();
        } catch (RuntimeException error) {
            logger.warn("Discord {} 요청을 시작하지 못했습니다 ({})", alertName,
                    error.getClass().getSimpleName());
        }
    }

    /**
     * 개발 환경의 보호된 테스트 경로에서만 호출한다. 반환값 SENT는 Discord가 2xx 응답을 돌려준 경우에만 나온다.
     */
    public TestAlertResult sendTestAlert() {
        if (webhookUrl == null || webhookUrl.isBlank()) {
            return TestAlertResult.NOT_CONFIGURED;
        }

        long now = System.currentTimeMillis();
        if (!claimTestAlertSlot(now)) {
            return TestAlertResult.RATE_LIMITED;
        }

        Map<String, Object> payload = Map.of(
                "content", "🧪 **기웃 Discord 연결 테스트**\n환경: " + environment
                        + "\n이 메시지가 보이면 개발 서버에서 Discord webhook까지 연결된 것입니다.",
                "allowed_mentions", Map.of("parse", List.of()));

        try {
            webClient.post()
                    .uri(webhookUrl)
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(payload)
                    .retrieve()
                    .toBodilessEntity()
                    .timeout(REQUEST_TIMEOUT)
                    .block(REQUEST_TIMEOUT.plusSeconds(1));
            return TestAlertResult.SENT;
        } catch (RuntimeException error) {
            logger.warn("Discord 연결 테스트 전송 실패 ({})", error.getClass().getSimpleName());
            return TestAlertResult.FAILED;
        }
    }

    private boolean claimTestAlertSlot(long now) {
        while (true) {
            long previous = lastTestAlertAtMillis.get();
            if (now - previous < TEST_ALERT_COOLDOWN_MILLIS) {
                return false;
            }
            if (lastTestAlertAtMillis.compareAndSet(previous, now)) {
                return true;
            }
        }
    }

    private boolean claimAlertSlot(long now) {
        while (true) {
            long previous = lastAlertAtMillis.get();
            if (now - previous < ALERT_COOLDOWN_MILLIS) {
                return false;
            }
            if (lastAlertAtMillis.compareAndSet(previous, now)) {
                return true;
            }
        }
    }

    private String bestMatchingRoute(HttpServletRequest request) {
        Object route = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        return route instanceof String pattern ? pattern : "(경로 확인 불가)";
    }
}
