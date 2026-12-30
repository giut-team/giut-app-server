package com.giut.server.global.alert;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.servlet.HandlerMapping;

class DiscordAlertServiceTest {

    @Test
    void sendsAConfirmedTestMessageAndLimitsRepeatedTestRequests() throws Exception {
        AtomicReference<String> receivedPayload = new AtomicReference<>();
        AtomicInteger receivedCount = new AtomicInteger();

        HttpServer mockDiscord = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockDiscord.createContext("/webhook/test", exchange -> {
            receivedPayload.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            receivedCount.incrementAndGet();
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        mockDiscord.start();

        try {
            String webhookUrl = "http://127.0.0.1:" + mockDiscord.getAddress().getPort() + "/webhook/test";
            DiscordAlertService service = new DiscordAlertService(WebClient.create(), webhookUrl, "dev");

            assertThat(service.sendTestAlert()).isEqualTo(DiscordAlertService.TestAlertResult.SENT);
            assertThat(service.sendTestAlert()).isEqualTo(DiscordAlertService.TestAlertResult.RATE_LIMITED);
            assertThat(receivedCount).hasValue(1);
            assertThat(receivedPayload.get()).contains("기웃 Discord 연결 테스트", "환경: dev", "allowed_mentions");
        } finally {
            mockDiscord.stop(0);
        }
    }

    @Test
    void reportsMissingWebhookWithoutMakingANetworkRequest() {
        DiscordAlertService service = new DiscordAlertService(WebClient.create(), " ", "dev");

        assertThat(service.sendTestAlert()).isEqualTo(DiscordAlertService.TestAlertResult.NOT_CONFIGURED);
    }

    @Test
    void reportsWebhookFailureWithoutExposingRemoteErrorBody() throws Exception {
        HttpServer mockDiscord = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockDiscord.createContext("/webhook/test", exchange -> {
            byte[] body = "private remote response".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(500, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        mockDiscord.start();

        try {
            String webhookUrl = "http://127.0.0.1:" + mockDiscord.getAddress().getPort() + "/webhook/test";
            DiscordAlertService service = new DiscordAlertService(WebClient.create(), webhookUrl, "dev");

            assertThat(service.sendTestAlert()).isEqualTo(DiscordAlertService.TestAlertResult.FAILED);
        } finally {
            mockDiscord.stop(0);
        }
    }

    @Test
    void postsSanitizedAlertAndSuppressesRepeatedErrors() throws Exception {
        AtomicReference<String> receivedPayload = new AtomicReference<>();
        AtomicInteger receivedCount = new AtomicInteger();
        CountDownLatch received = new CountDownLatch(1);

        HttpServer mockDiscord = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockDiscord.createContext("/webhook/test", exchange -> {
            receivedPayload.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            receivedCount.incrementAndGet();
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
            received.countDown();
        });
        mockDiscord.start();

        try {
            String webhookUrl = "http://127.0.0.1:" + mockDiscord.getAddress().getPort() + "/webhook/test";
            DiscordAlertService service = new DiscordAlertService(WebClient.create(), webhookUrl, "test");
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/users/123");
            request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/api/users/{userId}");
            Exception exception = new IllegalStateException("must-not-leak-this-detail");

            service.notifyServerError(request, exception);
            assertThat(received.await(2, TimeUnit.SECONDS)).isTrue();

            service.notifyServerError(request, exception);

            assertThat(receivedCount).hasValue(1);
            assertThat(receivedPayload.get())
                    .contains("요청: GET /api/users/{userId}", "오류: 서버 내부 상태 오류 (IllegalStateException)",
                            "위치: DiscordAlertServiceTest.java:", "환경: test")
                    .doesNotContain("must-not-leak-this-detail", "/api/users/123")
                    .contains("allowed_mentions", "parse");
        } finally {
            mockDiscord.stop(0);
        }
    }
}
