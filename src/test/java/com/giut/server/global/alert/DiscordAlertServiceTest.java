package com.giut.server.global.alert;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.servlet.HandlerMapping;

class DiscordAlertServiceTest {

    private final DiscordWebhookSender sender = new DiscordWebhookSender(WebClient.create());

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
            DiscordAlertService service = new DiscordAlertService(sender, webhookUrl, "dev");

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
        DiscordAlertService service = new DiscordAlertService(sender, " ", "dev");

        assertThat(service.sendTestAlert()).isEqualTo(DiscordAlertService.TestAlertResult.NOT_CONFIGURED);
    }

    @ParameterizedTest
    @ValueSource(ints = {302, 500})
    void reportsWebhookFailureWithoutExposingRemoteErrorBody(int status) throws Exception {
        HttpServer mockDiscord = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockDiscord.createContext("/webhook/test", exchange -> {
            byte[] body = "private remote response".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        mockDiscord.start();

        try {
            String webhookUrl = "http://127.0.0.1:" + mockDiscord.getAddress().getPort() + "/webhook/test";
            DiscordAlertService service = new DiscordAlertService(sender, webhookUrl, "dev");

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
            DiscordAlertService service = new DiscordAlertService(sender, webhookUrl, "test");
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

    @Test
    void skipsApiDocsErrorWithoutSuppressingTheSameErrorOnOtherRoutes() {
        DiscordAlertService service = spy(new DiscordAlertService(sender, "http://unused", "test"));
        doNothing().when(service).sendAlert(any(), any(), any());
        MockHttpServletRequest apiDocs = new MockHttpServletRequest("GET", "/v3/api-docs");
        apiDocs.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/v3/api-docs");
        MockHttpServletRequest teams = new MockHttpServletRequest("GET", "/api/teams");
        teams.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/api/teams");
        Exception exception = new IllegalStateException();

        service.notifyServerError(apiDocs, exception);
        service.notifyServerError(teams, exception);

        verify(service).sendAlert(any(), any(), contains("\n요청: GET /api/teams\n"));
        verify(service, times(1)).sendAlert(any(), any(), any());
    }

    @Test
    void alertsJobErrorAndGroupsRepeatedJobProblem() {
        DiscordAlertService service = spy(new DiscordAlertService(sender, "http://unused", "test"));
        doNothing().when(service).sendAlert(any(), any(), any());

        service.notifyJobError("푸시 발송", new IllegalStateException());
        service.notifyJobProblem("푸시 발송", "인증 설정 오류");
        service.notifyJobProblem("푸시 발송", "인증 설정 오류");

        verify(service).sendAlert(any(), any(), contains("\n작업: 푸시 발송\n오류: 서버 내부 상태 오류 "
                + "(IllegalStateException)\n위치: DiscordAlertServiceTest.java:"));
        verify(service).sendAlert(any(), any(), contains("\n작업: 푸시 발송\n문제: 인증 설정 오류"));
    }

    @Test
    void tellsOmittedCountAndThatAlertsPauseAtTheLimit() {
        DiscordAlertService service = spy(new DiscordAlertService(sender, "http://unused", "test"));
        doNothing().when(service).sendAlert(any(), any(), any());
        Instant start = Instant.parse("2026-12-30T00:00:00Z");
        Clock clock = mock(Clock.class);
        when(clock.instant()).thenReturn(start, start, start.plus(Duration.ofMinutes(5)));
        ReflectionTestUtils.setField(service, "errorAlertLimiter", new ErrorAlertLimiter(clock));

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/teams");
        Exception repeated = new IllegalStateException();
        for (int count = 0; count < 3; count++) {
            service.notifyServerError(request, repeated);
        }
        for (int number = 2; number <= 10; number++) {
            service.notifyJobProblem("푸시 발송", "문제 " + number);
        }

        // 첫 알림, 5분 뒤 같은 오류, 다른 오류 9개. 두 번째 알림부터 10건이 한 5분 안에 있다.
        ArgumentCaptor<String> bodies = ArgumentCaptor.forClass(String.class);
        verify(service, times(11)).sendAlert(any(), any(), bodies.capture());
        List<String> sent = bodies.getAllValues();
        assertThat(sent.get(1)).contains("알리지 않은 같은 오류가 1번 더 있었습니다.");
        assertThat(sent.getLast()).contains("잠시 새 알림을 보내지 않습니다");
        assertThat(sent.subList(0, 10)).noneMatch(body -> body.contains("잠시 새 알림을 보내지 않습니다"));
    }
}
