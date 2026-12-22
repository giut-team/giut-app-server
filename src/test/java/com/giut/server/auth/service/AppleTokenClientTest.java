package com.giut.server.auth.service;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.giut.server.auth.exception.AppleApiException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/** Apple 토큰 응답 해석과 로그. 로그인 결과는 AppleWebLoginTest와 MobileAppleAuthTest가 확인한다. */
class AppleTokenClientTest {

    private static final String ID_TOKEN = "secret-id-token";
    private static final String REFRESH_TOKEN = "secret-refresh-token";

    private final Logger logger = (Logger) LoggerFactory.getLogger(AppleTokenClient.class);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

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
    void returnsBothTokensWithoutLoggingThem() {
        var tokens = exchange(HttpStatus.OK,
                "{\"id_token\":\"" + ID_TOKEN + "\",\"refresh_token\":\"" + REFRESH_TOKEN + "\"}");

        assertThat(tokens.identityToken()).isEqualTo(ID_TOKEN);
        assertThat(tokens.refreshToken()).isEqualTo(REFRESH_TOKEN);
        assertNoTokenInLogs();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"id_token\":\"" + ID_TOKEN + "\"}",
            "{\"id_token\":\"" + ID_TOKEN + "\",\"refresh_token\":null}",
            "{\"id_token\":\"" + ID_TOKEN + "\",\"refresh_token\":\"\"}"
    })
    void missingRefreshTokenOnlyLeavesWarning(String body) {
        var tokens = exchange(HttpStatus.OK, body);

        assertThat(tokens.identityToken()).isEqualTo(ID_TOKEN);
        assertThat(tokens.refreshToken()).isNull();
        assertThat(logs.list).extracting(ILoggingEvent::getLevel).containsExactly(Level.WARN);
        assertNoTokenInLogs();
    }

    @ParameterizedTest(name = "응답 {0}, 본문 [{1}]")
    @CsvSource(delimiter = '|', value = {
            "200 | {\"id_token\":null,\"refresh_token\":\"" + REFRESH_TOKEN + "\"}",
            "200 | {\"id_token\":\"\",\"refresh_token\":\"" + REFRESH_TOKEN + "\"}",
            "400 | {\"error\":\"invalid_client\",\"refresh_token\":\"" + REFRESH_TOKEN + "\"}",
            "503 | <html>" + REFRESH_TOKEN + "</html>",
    })
    void failureIsBadGatewayWithoutLoggingResponseBody(int status, String body) {
        assertThatThrownBy(() -> exchange(HttpStatus.valueOf(status), body))
                .isInstanceOfSatisfying(AppleApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.BAD_GATEWAY));
        assertNoTokenInLogs();
    }

    private AppleTokenClient.AppleTokenResponse exchange(HttpStatus status, String body) {
        WebClient webClient = WebClient.builder()
                .exchangeFunction(request -> Mono.just(ClientResponse.create(status)
                        .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE).body(body).build()))
                .build();
        return new AppleTokenClient(webClient, mock(AppleClientSecretProvider.class))
                .exchangeAuthorizationCode("apple-code", "com.giut.app", null);
    }

    private void assertNoTokenInLogs() {
        assertThat(logs.list).extracting(ILoggingEvent::getFormattedMessage)
                .noneMatch(message -> message.contains(ID_TOKEN) || message.contains(REFRESH_TOKEN));
    }
}
