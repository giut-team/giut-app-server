package com.giut.server.global.alert;

import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Discord webhook 주소를 검사하고 메시지를 보낸다.
 * 무엇을 언제 알릴지, 얼마나 자주 보낼지, 실패하면 어떻게 할지는 부르는 알림 서비스가 정한다.
 */
@Component
@RequiredArgsConstructor
public class DiscordWebhookSender {

    private static final Duration SEND_TIMEOUT = Duration.ofSeconds(3);

    private final WebClient webClient;

    /** 실제 discord.com webhook 경로가 아니면 null이다. 잘못되거나 변조된 설정값으로 다른 호스트에 요청하는 것을 막는다(SSRF 방지). */
    public static URI parseWebhook(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            URI uri = URI.create(value);
            return "https".equals(uri.getScheme()) && "discord.com".equals(uri.getRawAuthority())
                    && uri.getRawQuery() == null && uri.getRawFragment() == null
                    && uri.getPath().matches("/api/webhooks/[0-9]+/[A-Za-z0-9_.-]+") ? uri : null;
        } catch (IllegalArgumentException error) {
            return null;
        }
    }

    /**
     * 구독하면 한 번 보낸다. 2xx가 아닌 응답과 3초 초과는 오류로 끝난다.
     * 오류에는 webhook 주소와 원격 응답 본문이 들어 있을 수 있으므로 메시지를 로그에 남기지 않는다.
     */
    public Mono<Void> send(URI webhook, String content) {
        Map<String, Object> payload = Map.of("content", content,
                "allowed_mentions", Map.of("parse", List.of()));
        return Mono.defer(() -> webClient.post().uri(webhook).contentType(MediaType.APPLICATION_JSON)
                        .bodyValue(payload).exchangeToMono(response -> response.statusCode().is2xxSuccessful()
                                ? response.releaseBody() : response.<Void>createError()))
                .timeout(SEND_TIMEOUT);
    }
}
