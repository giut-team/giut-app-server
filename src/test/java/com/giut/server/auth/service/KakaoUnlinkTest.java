package com.giut.server.auth.service;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import com.giut.server.auth.exception.KakaoApiException;
import org.assertj.core.util.Throwables;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.reactive.MockClientHttpRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.ExchangeStrategies;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import reactor.core.publisher.Mono;

import java.net.ConnectException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.Mockito.mock;

/** 카카오 연결 해제 요청과 응답 해석, 로그. 카카오 서버 대신 가짜 응답을 쓴다. */
class KakaoUnlinkTest {

    private static final String ADMIN_KEY = "secret-admin-key";
    private static final String PROVIDER_ID = "1234567890123456789";

    private final Logger logger = (Logger) LoggerFactory.getLogger(KakaoService.class);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private final List<ClientRequest> requests = new ArrayList<>();

    @BeforeEach
    void captureLogs() {
        logger.setLevel(Level.TRACE);
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void releaseLogs() {
        logger.detachAppender(logs);
        logger.setLevel(null);
    }

    @Test
    void sendsMemberIdAsFormWithAdminKey() {
        unlink(ADMIN_KEY, respond(200, "{\"id\":" + PROVIDER_ID + "}"));

        assertThat(requests).singleElement().satisfies(request -> {
            assertThat(request.method()).isEqualTo(HttpMethod.POST);
            assertThat(request.url()).hasToString("https://kapi.kakao.com/v1/user/unlink");
            var sent = new MockClientHttpRequest(request.method(), request.url());
            request.writeTo(sent, ExchangeStrategies.withDefaults()).block();
            assertThat(sent.getHeaders().get(HttpHeaders.AUTHORIZATION)).containsExactly("KakaoAK " + ADMIN_KEY);
            assertThat(MediaType.APPLICATION_FORM_URLENCODED.isCompatibleWith(sent.getHeaders().getContentType())).isTrue();
            assertThat(sent.getBodyAsString().block().split("&"))
                    .containsExactlyInAnyOrder("target_id_type=user_id", "target_id=" + PROVIDER_ID);
        });
        assertNoAdminKeyInLogs();
    }

    @Test
    void alreadyUnlinkedMemberIsTreatedAsSuccess() {
        assertThatCode(() -> unlink(ADMIN_KEY, respond(400, "{\"msg\":\"not registered\",\"code\":-101}")))
                .doesNotThrowAnyException();
        assertThat(requests).hasSize(1);
    }

    @ParameterizedTest(name = "응답 {0}, 본문 [{1}]")
    @CsvSource(delimiter = '|', value = {
            "400 | {\"msg\":\"internal error\",\"code\":-1}",
            "401 | {\"msg\":\"wrong appKey(" + ADMIN_KEY + ") format\",\"code\":-401}",
            "403 | {\"msg\":\"ip mismatched! appKey(ADMIN) = " + ADMIN_KEY + "\",\"code\":-3}",
            "500 | <html>" + ADMIN_KEY + "</html>",
    })
    void otherErrorResponseFailsWithoutRevealingAdminKey(int status, String body) {
        assertUnlinkFails(respond(status, body));
    }

    @Test
    void unreachableOrUnresponsiveKakaoFails() {
        assertUnlinkFails(request -> Mono.error(new WebClientRequestException(
                new ConnectException("Connection refused"), request.method(), request.url(), request.headers())));
        assertTimeoutPreemptively(Duration.ofSeconds(7), () -> assertUnlinkFails(request -> Mono.never()));
    }

    @ParameterizedTest
    @CsvSource({"''", "' '"})
    void missingAdminKeyDoesNotCallKakao(String adminKey) {
        assertThatThrownBy(() -> unlink(adminKey, respond(200, "{}"))).isInstanceOf(IllegalStateException.class);
        assertThat(requests).isEmpty();
    }

    private void assertUnlinkFails(ExchangeFunction kakao) {
        assertThatThrownBy(() -> unlink(ADMIN_KEY, kakao)).isInstanceOf(KakaoApiException.class)
                .satisfies(e -> assertThat(Throwables.getStackTrace(e)).doesNotContain(ADMIN_KEY));
        assertThat(logs.list).isNotEmpty();
        assertNoAdminKeyInLogs();
    }

    private void unlink(String adminKey, ExchangeFunction kakao) {
        WebClient webClient = WebClient.builder().exchangeFunction(request -> {
            requests.add(request);
            return kakao.exchange(request);
        }).build();
        var service = new KakaoService(mock(KakaoAccountService.class), webClient);
        ReflectionTestUtils.setField(service, "adminKey", adminKey);
        service.unlink(PROVIDER_ID);
    }

    private static ExchangeFunction respond(int status, String body) {
        return request -> Mono.just(ClientResponse.create(HttpStatus.valueOf(status))
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE).body(body).build());
    }

    private void assertNoAdminKeyInLogs() {
        assertThat(logs.list).extracting(event -> event.getFormattedMessage()
                        + ThrowableProxyUtil.asString(event.getThrowableProxy()))
                .noneMatch(message -> message.contains(ADMIN_KEY));
    }
}
