package com.giut.server.auth.controller;

import com.giut.server.auth.repository.AppleRefreshTokenRepository;
import com.giut.server.auth.security.AppleJwkSourceConfig;
import com.giut.server.auth.service.AppleClientSecretProvider;
import com.giut.server.user.entity.User;
import com.giut.server.user.repository.UserRepository;
import com.giut.server.user.service.UserEmailEncryptor;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.KeySourceException;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSelector;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.reactive.MockClientHttpRequest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.ExchangeStrategies;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import javax.sql.DataSource;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 웹 Apple 로그인: 콜백 토큰과 인가 코드로 교환한 토큰을 모두 검증하고 기웃 JWT 쿠키를 발급한다.
 * Apple 서버 대신 WebClient의 ExchangeFunction을 바꿔 끼우고, 테스트에서 만든 RSA 키로 토큰에 서명한다.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:giut_apple_web_login;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.flyway.enabled=false",
        "spring.jpa.show-sql=false", "jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "jwt.expiration-time=3600000", "jwt.refresh-expiration-time=1209600000",
        "app.oauth.success-redirect-uri=https://web.example.com/",
        "apple.token-encryption-key=",
        "apple.client-id=store.giut.test", "apple.redirect-uri=https://api.example.com/api/oauth/apple/callback",
        "DISCORD_ALERT_WEBHOOK_URL=", "DISCORD_SLOW_API_WEBHOOK_URL=",
        "DISCORD_PROFILE_REPORT_WEBHOOK_URL=", "DISCORD_SLOW_API_ENABLED=false",
        "DISCORD_PROFILE_REPORT_ENABLED=false",
        // 2초마다 DB를 읽는 작업자가 측정 순간 커넥션을 잡으면 active 커넥션 수가 흔들린다.
        "app.ai-extraction.jobs.worker-enabled=false", "app.push.worker-enabled=false",
        "logging.level.org.hibernate.SQL=OFF", "logging.level.org.hibernate.orm.jdbc.bind=OFF"
})
class AppleWebLoginTest {

    private static final String KEYS_URL = "https://appleid.apple.com/auth/keys";
    private static final String TOKEN_URL = "https://appleid.apple.com/auth/token";
    private static final String WEB_CLIENT_ID = "store.giut.test";
    private static final String NONCE = "test-nonce";
    private static final String APPLE_USER_ID = "001234.apple-user.0001";
    private static final String EMAIL = "student@privaterelay.appleid.com";
    private static final String USER_JSON = "{\"name\":{\"firstName\":\"길동\",\"lastName\":\"홍\"}}";

    private static RSAKey signingKey;

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository users;
    @Autowired private UserEmailEncryptor emailEncryptor;
    @Autowired private AppleRefreshTokenRepository refreshTokens;
    @Autowired private DataSource dataSource;
    @MockitoBean private ExchangeFunction exchange;
    @MockitoBean private AppleClientSecretProvider clientSecretProvider;
    @Autowired private FreshAppleJwkSource appleJwkSource;

    private final List<AppleCall> appleCalls = new CopyOnWriteArrayList<>();
    private MockMvc mvc;

    /** Apple 호출 순간의 트랜잭션·커넥션 상태. */
    private record AppleCall(String url, boolean transactionActive, int activeConnections, int pendingConnections) {
    }

    @BeforeAll
    static void createSigningKey() throws Exception {
        signingKey = new RSAKeyGenerator(2048).keyID("test-kid").generate();
    }

    @BeforeEach
    void setUp() throws Exception {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        when(clientSecretProvider.createClientSecret(WEB_CLIENT_ID)).thenReturn("test-client-secret");
        appleJwkSource.reset();
    }

    @AfterEach
    void cleanUp() {
        refreshTokens.deleteAll();
        users.deleteAll();
    }

    @Test
    void authorizationRedirectsToAppleWithEncodedQueryAndMatchingStateAndNonce() throws Exception {
        var response = mvc.perform(get("/api/oauth/apple/authorization"))
                .andExpect(status().isFound())
                .andReturn().getResponse();

        Cookie state = response.getCookie("giut_apple_oauth_state");
        Cookie nonce = response.getCookie("giut_apple_oauth_nonce");
        assertThat(state).isNotNull();
        assertThat(nonce).isNotNull();
        URI location = URI.create(response.getHeader(HttpHeaders.LOCATION));
        assertThat(location).hasScheme("https").hasHost("appleid.apple.com").hasPath("/auth/authorize");
        assertThat(location.getRawQuery().split("&")).containsExactlyInAnyOrder(
                "client_id=store.giut.test",
                "redirect_uri=https://api.example.com/api/oauth/apple/callback",
                "response_type=code%20id_token",
                "response_mode=form_post",
                "scope=name%20email",
                "state=" + state.getValue(),
                "nonce=" + nonce.getValue());
    }

    @Test
    void callbackCreatesAppleUserAndWritesLoginCookies() throws Exception {
        stubAppleKeys();
        stubAppleToken(HttpStatus.OK, tokenResponse(APPLE_USER_ID));

        mvc.perform(callbackRequest(APPLE_USER_ID))
                .andExpect(status().isFound())
                .andExpect(header().string(HttpHeaders.LOCATION, "https://web.example.com/"))
                .andExpect(cookie().exists("giut_access_token"))
                .andExpect(cookie().exists("giut_refresh_token"));

        assertThat(users.findByAppleId(APPLE_USER_ID))
                .get().satisfies(user -> {
                    assertThat(emailEncryptor.decrypt(user.getEmail())).isEqualTo(EMAIL);
                    assertThat(user.getNickname()).isEqualTo("홍길동");
                    assertThat(user.getAppleId()).isEqualTo(APPLE_USER_ID);
                    assertThat(user.getKakaoId()).isNull();
                });
    }

    @ParameterizedTest
    @MethodSource("longAppleFirstNames")
    void newMemberWithLongAppleNameIsCreatedWithNicknameCutToColumnLength(String firstName, String nickname) throws Exception {
        stubAppleKeys();
        stubAppleToken(HttpStatus.OK, tokenResponse(APPLE_USER_ID));
        String longName = "{\"name\":{\"firstName\":\"" + firstName + "\",\"lastName\":\"홍\"}}";

        mvc.perform(callbackRequest(APPLE_USER_ID).with(request -> {
            request.setParameter("user", longName);
            return request;
        })).andExpect(status().isFound());

        assertThat(users.findAll()).extracting(User::getNickname).containsExactly(nickname);
    }

    /** 두 번째 이름은 이모지가 50자 경계에 걸린다. 반쪽만 남기지 않고 통째로 뺀다. */
    private static List<Arguments> longAppleFirstNames() {
        return List.of(
                arguments("가".repeat(50), "홍" + "가".repeat(49)),
                arguments("가".repeat(48) + "😀", "홍" + "가".repeat(48)));
    }

    @Test
    void callbackReusesExistingAppleUser() throws Exception {
        User existing = users.save(User.createOAuthUser(EMAIL, "기존", User.OAuthProvider.APPLE, APPLE_USER_ID));
        stubAppleKeys();
        stubAppleToken(HttpStatus.OK, tokenResponse(APPLE_USER_ID));

        mvc.perform(callbackRequest(APPLE_USER_ID))
                .andExpect(status().isFound())
                .andExpect(cookie().exists("giut_access_token"));
        assertThat(users.findAll()).extracting(User::getId).containsExactly(existing.getId());
    }

    @Test
    void mismatchedAppleUserBetweenCallbackAndExchangedTokenIsUnauthorized() throws Exception {
        stubAppleKeys();
        stubAppleToken(HttpStatus.OK, tokenResponse("001234.other-user.0002"));

        mvc.perform(callbackRequest(APPLE_USER_ID))
                .andExpect(status().isUnauthorized())
                .andExpect(cookie().doesNotExist("giut_access_token"));
        assertThat(users.count()).isZero();
    }

    @Test
    void codeIsExchangedWithWebClientIdAndRedirectUri() throws Exception {
        stubAppleKeys();
        stubAppleToken(HttpStatus.OK, tokenResponse(APPLE_USER_ID));

        mvc.perform(callbackRequest(APPLE_USER_ID)).andExpect(status().isFound());

        assertThat(exchangeForm().split("&")).contains(
                "client_id=" + WEB_CLIENT_ID,
                "redirect_uri=https%3A%2F%2Fapi.example.com%2Fapi%2Foauth%2Fapple%2Fcallback");
    }

    @ParameterizedTest(name = "콜백 토큰 aud={0}, 교환 토큰 aud={1}")
    @CsvSource({"com.giut.app, " + WEB_CLIENT_ID, WEB_CLIENT_ID + ", com.giut.app"})
    void tokenIssuedForMobileAppIsUnauthorizedOnWebCallback(String callbackAudience, String exchangedAudience) throws Exception {
        stubAppleKeys();
        stubAppleToken(HttpStatus.OK, tokenResponseWithToken(identityToken(APPLE_USER_ID, null, signingKey, exchangedAudience)));

        mvc.perform(callbackRequestWithToken(identityToken(APPLE_USER_ID, NONCE, signingKey, callbackAudience)))
                .andExpect(status().isUnauthorized())
                .andExpect(cookie().doesNotExist("giut_access_token"));
        assertThat(users.count()).isZero();
    }

    @Test
    void callbackCreatesSeparateMemberWhenKakaoMemberUsesTheSameEmail() throws Exception {
        Long existingId = users.save(User.createOAuthUser(EMAIL, "기존", User.OAuthProvider.KAKAO, "kakao-user")).getId();
        User existing = users.findById(existingId).orElseThrow();
        stubAppleKeys();
        stubAppleToken(HttpStatus.OK, tokenResponse(APPLE_USER_ID));

        mvc.perform(callbackRequest(APPLE_USER_ID))
                .andExpect(status().isFound())
                .andExpect(cookie().exists("giut_access_token"))
                .andExpect(cookie().exists("giut_refresh_token"));

        assertThat(users.count()).isEqualTo(2);
        assertThat(users.findById(existingId)).get().usingRecursiveComparison().isEqualTo(existing);
        assertThat(users.findByAppleId(APPLE_USER_ID)).get().satisfies(created -> {
            assertThat(created.getId()).isNotEqualTo(existingId);
            assertThat(emailEncryptor.decrypt(created.getEmail())).isEqualTo(EMAIL);
            assertThat(created.getKakaoId()).isNull();
        });
    }

    @Test
    void malformedIdentityTokenIsUnauthorized() throws Exception {
        mvc.perform(callbackRequestWithToken("not-a-jwt"))
                .andExpect(status().isUnauthorized())
                .andExpect(cookie().doesNotExist("giut_access_token"));
    }

    @Test
    void authorizationCodeRejectedByAppleIsUnauthorized() throws Exception {
        stubAppleKeys();
        stubAppleToken(HttpStatus.BAD_REQUEST, "{\"error\":\"invalid_grant\"}");

        mvc.perform(callbackRequest(APPLE_USER_ID))
                .andExpect(status().isUnauthorized())
                .andExpect(cookie().doesNotExist("giut_access_token"));
        assertThat(users.count()).isZero();
    }

    @ParameterizedTest(name = "{0} 응답 {1}, 본문 [{2}]")
    @CsvSource(delimiter = '|', value = {
            "https://appleid.apple.com/auth/token | 400 | {\"error\":\"invalid_client\"}",
            "https://appleid.apple.com/auth/token | 503 | {\"error\":\"server_error\"}",
            "https://appleid.apple.com/auth/token | 200 | ''",
            "https://appleid.apple.com/auth/token | 200 | {}",
            "https://appleid.apple.com/auth/keys  | 500 | {\"error\":\"server_error\"}",
    })
    void appleFailureReturnsBadGatewayWithoutCreatingUser(String failingUrl, int status, String body) throws Exception {
        if (failingUrl.equals(KEYS_URL)) {
            stubApple(HttpMethod.GET, KEYS_URL, HttpStatus.valueOf(status), body);
        } else {
            stubAppleKeys();
            stubAppleToken(HttpStatus.valueOf(status), body);
        }

        mvc.perform(callbackRequest(APPLE_USER_ID))
                .andExpect(status().isBadGateway())
                .andExpect(cookie().doesNotExist("giut_access_token"));
        assertThat(users.count()).isZero();
    }

    /** 이 클래스는 암호화 키 없이 뜬다. 키가 있을 때의 저장은 MobileAppleAuthTest가 확인한다. */
    @Test
    void missingEncryptionKeyReturnsBadGatewayWithoutCreatingUserOrToken() throws Exception {
        stubAppleKeys();
        stubAppleToken(HttpStatus.OK, "{\"id_token\":\"" + identityToken(APPLE_USER_ID, null, signingKey, WEB_CLIENT_ID)
                + "\",\"refresh_token\":\"apple-refresh-token\"}");

        mvc.perform(callbackRequest(APPLE_USER_ID))
                .andExpect(status().isBadGateway())
                .andExpect(cookie().doesNotExist("giut_access_token"));
        assertThat(users.count()).isZero();
        assertThat(refreshTokens.count()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {KEYS_URL, TOKEN_URL})
    void unresponsiveAppleTimesOutWithBadGatewayWithoutHoldingConnection(String hangingUrl) throws Exception {
        if (hangingUrl.equals(KEYS_URL)) {
            stubApple(HttpMethod.GET, KEYS_URL, Mono.never());
        } else {
            stubAppleKeys();
            stubApple(HttpMethod.POST, TOKEN_URL, Mono.never());
        }
        var request = callbackRequest(APPLE_USER_ID);

        assertTimeoutPreemptively(Duration.ofSeconds(7), () -> {
            long startedAt = System.nanoTime();
            mvc.perform(request).andExpect(status().isBadGateway());
            assertThat(Duration.ofNanos(System.nanoTime() - startedAt)).isGreaterThanOrEqualTo(Duration.ofMillis(4_500));
        });
        assertThat(appleCalls).last().satisfies(call -> {
            assertThat(call.url()).isEqualTo(hangingUrl);
            assertThat(call.transactionActive()).isFalse();
            assertThat(call.activeConnections()).isZero();
            assertThat(call.pendingConnections()).isZero();
        });
        assertThat(users.count()).isZero();
    }

    @Test
    void appleCallsRunWithoutTransactionOrDatabaseConnection() throws Exception {
        stubAppleKeys();
        stubAppleToken(HttpStatus.OK, tokenResponse(APPLE_USER_ID));

        mvc.perform(callbackRequest(APPLE_USER_ID)).andExpect(status().isFound());

        // 콜백 토큰 검증(JWKS) → 인가 코드 교환 순서로 Apple을 부른다. 교환 토큰 검증은 캐시한 공개키를 쓴다.
        assertThat(appleCalls).extracting(AppleCall::url).containsExactly(KEYS_URL, TOKEN_URL);
        assertThat(appleCalls).allSatisfy(call -> {
            assertThat(call.transactionActive()).as("%s 호출 중 트랜잭션", call.url()).isFalse();
            assertThat(call.activeConnections()).as("%s 호출 중 active 커넥션", call.url()).isZero();
            assertThat(call.pendingConnections()).as("%s 호출 중 pending 커넥션", call.url()).isZero();
        });
        assertThat(users.findByAppleId(APPLE_USER_ID)).isPresent();
    }

    @Test
    void applePublicKeysAreFetchedOnceAcrossLogins() throws Exception {
        stubAppleKeys();
        stubAppleToken(HttpStatus.OK, tokenResponse(APPLE_USER_ID));

        mvc.perform(callbackRequest(APPLE_USER_ID)).andExpect(status().isFound());
        mvc.perform(callbackRequest(APPLE_USER_ID)).andExpect(status().isFound());

        assertThat(appleCalls).extracting(AppleCall::url).containsExactly(KEYS_URL, TOKEN_URL, TOKEN_URL);
    }

    @Test
    void unknownKeyIdsAreUnauthorizedWithoutFetchingKeysEveryTime() throws Exception {
        stubAppleKeys();
        RSAKey forgedKey = new RSAKeyGenerator(2048).keyID("forged-kid").generate();

        for (int i = 0; i < 3; i++) {
            mvc.perform(callbackRequest(APPLE_USER_ID, forgedKey)).andExpect(status().isUnauthorized());
        }

        assertThat(appleCalls).extracting(AppleCall::url).containsOnly(KEYS_URL).hasSizeLessThanOrEqualTo(2);
        assertThat(users.count()).isZero();
    }

    /** 인가 요청이 남기는 state·nonce 쿠키를 그대로 실어 Apple의 form_post 콜백을 흉내 낸다. */
    private MockHttpServletRequestBuilder callbackRequest(String callbackAppleUserId) throws Exception {
        return callbackRequest(callbackAppleUserId, signingKey);
    }

    private MockHttpServletRequestBuilder callbackRequest(String callbackAppleUserId, RSAKey key) throws Exception {
        return callbackRequestWithToken(identityToken(callbackAppleUserId, NONCE, key, WEB_CLIENT_ID));
    }

    private MockHttpServletRequestBuilder callbackRequestWithToken(String identityToken) {
        Cookie state = new Cookie("giut_apple_oauth_state", "test-state");
        Cookie nonce = new Cookie("giut_apple_oauth_nonce", NONCE);
        return post("/api/oauth/apple/callback")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .param("code", "apple-code")
                .param("id_token", identityToken)
                .param("state", state.getValue())
                .param("user", USER_JSON)
                .cookie(state, nonce);
    }

    private String tokenResponse(String appleUserId) throws Exception {
        return tokenResponseWithToken(identityToken(appleUserId, null, signingKey, WEB_CLIENT_ID));
    }

    private String tokenResponseWithToken(String identityToken) {
        return "{\"id_token\":\"" + identityToken + "\"}";
    }

    /** Apple 토큰 교환 요청의 form 본문. */
    private String exchangeForm() {
        var requests = ArgumentCaptor.forClass(ClientRequest.class);
        verify(exchange, atLeastOnce()).exchange(requests.capture());
        ClientRequest tokenRequest = requests.getAllValues().stream()
                .filter(request -> TOKEN_URL.equals(request.url().toString()))
                .findFirst().orElseThrow();
        var sent = new MockClientHttpRequest(tokenRequest.method(), tokenRequest.url());
        tokenRequest.writeTo(sent, ExchangeStrategies.withDefaults()).block();
        return sent.getBodyAsString().block();
    }

    private String identityToken(String appleUserId, String nonce, RSAKey key, String audience) throws Exception {
        JWTClaimsSet.Builder claims = new JWTClaimsSet.Builder()
                .issuer("https://appleid.apple.com")
                .audience(audience)
                .subject(appleUserId)
                .claim("email", EMAIL)
                .expirationTime(Date.from(Instant.now().plusSeconds(600)));
        if (nonce != null) {
            claims.claim("nonce", nonce);
        }
        SignedJWT jwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(), claims.build());
        jwt.sign(new RSASSASigner(key));
        return jwt.serialize();
    }

    private void stubAppleKeys() {
        stubApple(HttpMethod.GET, KEYS_URL, HttpStatus.OK, new JWKSet(signingKey.toPublicJWK()).toString());
    }

    private void stubAppleToken(HttpStatus status, String body) {
        stubApple(HttpMethod.POST, TOKEN_URL, status, body);
    }

    private void stubApple(HttpMethod method, String url, HttpStatus status, String body) {
        stubApple(method, url, Mono.just(ClientResponse.create(status)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .body(body)
                .build()));
    }

    private void stubApple(HttpMethod method, String url, Mono<ClientResponse> response) {
        HikariDataSource hikari = unwrapHikari();
        when(exchange.exchange(argThat(request -> request != null && method.equals(request.method())
                && url.equals(request.url().toString()))))
                .thenAnswer(invocation -> {
                    var pool = hikari.getHikariPoolMXBean();
                    appleCalls.add(new AppleCall(url, TransactionSynchronizationManager.isActualTransactionActive(),
                            pool.getActiveConnections(), pool.getThreadsAwaitingConnection()));
                    return response;
                });
    }

    private HikariDataSource unwrapHikari() {
        try {
            return dataSource.unwrap(HikariDataSource.class);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class AppleClientConfiguration {
        @Bean
        @Primary
        WebClient appleTestWebClient(ExchangeFunction exchange) {
            return WebClient.builder().exchangeFunction(exchange).build();
        }

        @Bean
        @Primary
        FreshAppleJwkSource freshAppleJwkSource(WebClient webClient) throws Exception {
            return new FreshAppleJwkSource(webClient);
        }
    }

    /** 운영과 같은 캐시 설정을 쓰되, 테스트마다 빈 캐시에서 시작하도록 새로 만든다. */
    static class FreshAppleJwkSource implements JWKSource<SecurityContext> {
        private final WebClient webClient;
        private volatile JWKSource<SecurityContext> delegate;

        FreshAppleJwkSource(WebClient webClient) throws Exception {
            this.webClient = webClient;
            reset();
        }

        void reset() throws Exception {
            delegate = AppleJwkSourceConfig.create(webClient);
        }

        @Override
        public List<JWK> get(JWKSelector selector, SecurityContext context) throws KeySourceException {
            return delegate.get(selector, context);
        }
    }
}
