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
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.reactive.MockClientHttpRequest;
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
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Apple 토큰 응답 해석과 폐기 요청, 로그. 로그인 결과는 AppleWebLoginTest와 MobileAppleAuthTest가 확인한다. */
class AppleTokenClientTest {

    private static final String ID_TOKEN = "secret-id-token";
    private static final String REFRESH_TOKEN = "secret-refresh-token";
    private static final String CLIENT_ID = "com.giut.app";
    private static final String CLIENT_SECRET = "secret-client-jwt";

    private final Logger logger = (Logger) LoggerFactory.getLogger(AppleTokenClient.class);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private final AppleClientSecretProvider clientSecretProvider = mock(AppleClientSecretProvider.class);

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

    @Test
    void revocationSendsTokenAsFormWithTheGivenClientCredentials() {
        List<ClientRequest> requests = new ArrayList<>();

        revoke(request -> {
            requests.add(request);
            return Mono.just(ClientResponse.create(HttpStatus.OK).build());
        });

        assertThat(requests).singleElement().satisfies(request -> {
            assertThat(request.method()).isEqualTo(HttpMethod.POST);
            assertThat(request.url()).hasToString("https://appleid.apple.com/auth/revoke");
            var sent = new MockClientHttpRequest(request.method(), request.url());
            request.writeTo(sent, ExchangeStrategies.withDefaults()).block();
            assertThat(MediaType.APPLICATION_FORM_URLENCODED.isCompatibleWith(sent.getHeaders().getContentType())).isTrue();
            assertThat(sent.getBodyAsString().block().split("&")).containsExactlyInAnyOrder(
                    "client_id=" + CLIENT_ID, "client_secret=" + CLIENT_SECRET,
                    "token=" + REFRESH_TOKEN, "token_type_hint=refresh_token");
        });
        assertNoTokenInLogs();
    }

    @ParameterizedTest(name = "응답 {0}, 본문 [{1}]")
    @CsvSource(delimiter = '|', value = {
            "400 | {\"error\":\"invalid_client\",\"token\":\"" + REFRESH_TOKEN + "\"}",
            "400 | ''",
            "503 | <html>" + REFRESH_TOKEN + "</html>",
    })
    void rejectedRevocationIsAppleErrorWithoutRevealingSecrets(int status, String body) {
        assertRevocationFails(request -> Mono.just(ClientResponse.create(HttpStatus.valueOf(status)).body(body).build()));
    }

    @Test
    void unreachableOrUnresponsiveAppleFailsRevocation() {
        assertRevocationFails(request -> Mono.error(new WebClientRequestException(
                new ConnectException("Connection refused"), request.method(), request.url(), request.headers())));
        assertTimeoutPreemptively(Duration.ofSeconds(7), () -> assertRevocationFails(request -> Mono.never()));
    }

    @Test
    void revocationWithoutClientSecretDoesNotCallApple() {
        when(clientSecretProvider.createClientSecret(CLIENT_ID)).thenThrow(new IllegalStateException("Apple 키 설정 없음"));
        var called = new AtomicBoolean();

        assertThatThrownBy(() -> new AppleTokenClient(webClient(request -> {
            called.set(true);
            return Mono.just(ClientResponse.create(HttpStatus.OK).build());
        }), clientSecretProvider).revokeRefreshToken(REFRESH_TOKEN, CLIENT_ID)).isInstanceOf(IllegalStateException.class);
        assertThat(called).isFalse();
    }

    private void assertRevocationFails(ExchangeFunction apple) {
        assertThatThrownBy(() -> revoke(apple)).isInstanceOf(AppleApiException.class)
                .message().doesNotContain(REFRESH_TOKEN, CLIENT_SECRET);
        assertNoTokenInLogs();
    }

    private void revoke(ExchangeFunction apple) {
        when(clientSecretProvider.createClientSecret(CLIENT_ID)).thenReturn(CLIENT_SECRET);
        new AppleTokenClient(webClient(apple), clientSecretProvider).revokeRefreshToken(REFRESH_TOKEN, CLIENT_ID);
    }

    private static WebClient webClient(ExchangeFunction apple) {
        return WebClient.builder().exchangeFunction(apple).build();
    }

    private AppleTokenClient.AppleTokenResponse exchange(HttpStatus status, String body) {
        WebClient webClient = webClient(request -> Mono.just(ClientResponse.create(status)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE).body(body).build()));
        return new AppleTokenClient(webClient, clientSecretProvider)
                .exchangeAuthorizationCode("apple-code", CLIENT_ID, null);
    }

    private void assertNoTokenInLogs() {
        assertThat(logs.list).extracting(ILoggingEvent::getFormattedMessage)
                .noneMatch(message -> message.contains(ID_TOKEN) || message.contains(REFRESH_TOKEN)
                        || message.contains(CLIENT_SECRET));
    }
}
