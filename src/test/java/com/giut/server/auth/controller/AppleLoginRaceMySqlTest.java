package com.giut.server.auth.controller;

import com.giut.server.auth.entity.AppleRefreshToken;
import com.giut.server.auth.repository.AppleRefreshTokenRepository;
import com.giut.server.auth.service.AppleClientSecretProvider;
import com.giut.server.user.entity.User;
import com.giut.server.user.repository.UserRepository;
import com.giut.server.user.service.UserEmailEncryptor;
import com.giut.server.user.service.UserWithdrawalService;
import com.giut.server.user.support.PersonalDataFixture;
import com.google.gson.JsonParser;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import jakarta.persistence.EntityManager;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.http.client.reactive.MockClientHttpRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.encrypt.AesBytesEncryptor;
import org.springframework.security.crypto.encrypt.AesBytesEncryptor.CipherAlgorithm;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.ExchangeStrategies;
import reactor.core.publisher.Mono;

import javax.crypto.spec.SecretKeySpec;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Apple 로그인 두 개가 동시에 회원이나 토큰을 저장할 때를 MySQL의 실제 unique 제약으로 확인한다.
 * 두 요청이 모두 "저장된 값이 없다"는 조회 결과를 받은 뒤에 저장하도록, 조회가 끝난 자리에서 서로를 기다리게 한다.
 * 운영과 같은 요청 단위 EntityManager(Open Session In View)에서 재시도가 동작하는지 보려고 컨트롤러로 요청한다.
 * 직접 켤 때만 실행한다. 폐기용 스키마이므로 공유 DB를 가리키면 안 된다.
 */
@EnabledIfEnvironmentVariable(named = "GIUT_AUTH_MYSQL_TEST", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33399/giut_apple_login_race_test?createDatabaseIfNotExist=true&useSSL=false&allowPublicKeyRetrieval=true",
        "spring.datasource.username=root", "spring.datasource.password=giut-local-test",
        "spring.datasource.driver-class-name=com.mysql.cj.jdbc.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.MySQLDialect",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.flyway.enabled=false",
        "jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "jwt.expiration-time=3600000", "jwt.refresh-expiration-time=1209600000",
        "app.oauth.success-redirect-uri=https://web.example.com/",
        "apple.token-encryption-key=" + MobileAppleAuthTest.ENCRYPTION_KEY,
        "apple.client-id=" + AppleLoginRaceMySqlTest.WEB_CLIENT_ID,
        "apple.mobile-client-id=" + AppleLoginRaceMySqlTest.MOBILE_CLIENT_ID,
        "apple.redirect-uri=https://api.example.com/api/oauth/apple/callback",
        "DISCORD_ALERT_WEBHOOK_URL=", "DISCORD_SLOW_API_WEBHOOK_URL=",
        "DISCORD_PROFILE_REPORT_WEBHOOK_URL=", "DISCORD_SLOW_API_ENABLED=false",
        "DISCORD_PROFILE_REPORT_ENABLED=false",
        "app.ai-extraction.jobs.worker-enabled=false", "app.push.worker-enabled=false"
})
@Import(AppleWebLoginTest.AppleClientConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class AppleLoginRaceMySqlTest {

    static final String WEB_CLIENT_ID = "store.giut.test";
    static final String MOBILE_CLIENT_ID = "com.giut.app";
    private static final String TOKEN_URL = "https://appleid.apple.com/auth/token";
    private static final String NONCE = "test-nonce";
    /** 앱이 Apple에 넘기는 값: NONCE의 SHA-256 소문자 hex. */
    private static final String HASHED_NONCE = "ed04c4e9ea6c49cf9ceb39098787c5b9842524f96b07ef45305476a11caec9b4";

    private static RSAKey signingKey;

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository users;
    @Autowired private UserEmailEncryptor emailEncryptor;
    @Autowired private AppleRefreshTokenRepository refreshTokens;
    @Autowired private AppleWebLoginTest.FreshAppleJwkSource appleJwkSource;
    @Autowired private RaceGate gate;
    @Autowired private UserWithdrawalService withdrawals;
    @Autowired private EntityManager em;
    @Autowired private TransactionTemplate transactions;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private ExchangeFunction exchange;
    @MockitoBean private AppleClientSecretProvider clientSecretProvider;

    /** 테스트마다 다른 값을 쓴다. 앞 테스트가 지운 행과 unique 값이 같으면 운영에는 없는 deadlock이 난다. */
    private final String appleUserId = "001234." + UUID.randomUUID();
    private final String email = appleUserId + "@example.com";

    private final ExecutorService executor = Executors.newFixedThreadPool(2);
    private final Map<String, String> tokenResponsesByCode = new ConcurrentHashMap<>();
    private final AtomicInteger tokenExchanges = new AtomicInteger();
    private MockMvc mvc;
    private PersonalDataFixture personalData;

    @BeforeAll
    static void createSigningKey() throws Exception {
        signingKey = new RSAKeyGenerator(2048).keyID("test-kid").generate();
    }

    @BeforeEach
    void setUp() throws Exception {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        personalData = new PersonalDataFixture(em, transactions, jdbc);
        when(clientSecretProvider.createClientSecret(anyString())).thenReturn("client-secret");
        when(exchange.exchange(any())).thenAnswer(invocation -> Mono.just(ClientResponse.create(HttpStatus.OK)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .body(appleResponse(invocation.getArgument(0))).build()));
        appleJwkSource.reset();
    }

    @AfterEach
    void cleanUp() {
        gate.disarm();
        executor.shutdownNow();
        personalData.deleteAll();
        refreshTokens.deleteAll();
        users.deleteAll();
    }

    @Test
    void existingMemberWithoutStoredTokenLoggingInTwiceAtOnceSucceedsWithOneToken(CapturedOutput output) throws Exception {
        Long existingId = users.save(User.createOAuthUser(email, "학생", User.OAuthProvider.APPLE, appleUserId)).getId();
        gate.meetAfter("findByUser_IdAndClientId");

        List<MockHttpServletResponse> responses = sendAtOnce(
                mobileLogin(appleUserId, "app-secret-1"), mobileLogin(appleUserId, "app-secret-2"));

        assertThat(responses).extracting(MockHttpServletResponse::getStatus).containsExactly(200, 200);
        assertThat(responses).extracting(AppleLoginRaceMySqlTest::memberId).containsOnly(existingId);
        assertThat(storedTokens()).singleElement().isIn(
                MOBILE_CLIENT_ID + "=app-secret-1", MOBILE_CLIENT_ID + "=app-secret-2");
        assertRetriedOnceWithoutCallingAppleAgain();
        assertThat(output).contains("Apple login retried").doesNotContain("app-secret");
    }

    @Test
    void newMemberLoggingInTwiceAtOnceCreatesOneMemberWithOneToken() throws Exception {
        gate.meetAfter("findByAppleId");

        List<MockHttpServletResponse> responses = sendAtOnce(
                mobileLogin(appleUserId, "app-secret-1"), mobileLogin(appleUserId, "app-secret-2"));

        assertThat(responses).extracting(MockHttpServletResponse::getStatus).containsExactly(200, 200);
        assertThat(users.findAll()).singleElement().satisfies(member ->
                assertThat(responses).extracting(AppleLoginRaceMySqlTest::memberId).containsOnly(member.getId()));
        assertThat(storedTokens()).singleElement().isIn(
                MOBILE_CLIENT_ID + "=app-secret-1", MOBILE_CLIENT_ID + "=app-secret-2");
        assertRetriedOnceWithoutCallingAppleAgain();
    }

    @Test
    void newMemberLoggingInOnWebAndMobileAtOnceCreatesOneMemberWithTokenPerClient() throws Exception {
        gate.meetAfter("findByAppleId");

        List<MockHttpServletResponse> responses = sendAtOnce(
                webLogin(appleUserId, "web-secret"), mobileLogin(appleUserId, "app-secret"));

        assertThat(responses).extracting(MockHttpServletResponse::getStatus).containsExactly(302, 200);
        assertThat(responses.get(0).getRedirectedUrl()).startsWith("https://web.example.com/");
        assertThat(users.findAll()).singleElement().extracting(User::getId).isEqualTo(memberId(responses.get(1)));
        assertThat(storedTokens()).containsExactlyInAnyOrder(
                WEB_CLIENT_ID + "=web-secret", MOBILE_CLIENT_ID + "=app-secret");
        assertRetriedOnceWithoutCallingAppleAgain();
    }

    /** 예약 작업이 폐기하기 전에 다시 가입하면 남은 토큰도 새 회원에게 옮겨진다. */
    @ParameterizedTest(name = "정보를 지우지 않던 때 탈퇴 {0}")
    @ValueSource(booleans = {false, true})
    void withdrawnMemberLoggingInOnWebAndMobileAtOnceJoinsAsOneNewMemberWithBothTokens(boolean withdrawnBeforeErasure)
            throws Exception {
        assertThat(send(webLogin(appleUserId, "old-web-secret")).getStatus()).isEqualTo(302);
        Long oldId = users.findAll().getFirst().getId();
        personalData.save(oldId, oldId);
        personalData.saveOtherMembersPortfolios();
        if (withdrawnBeforeErasure) {
            jdbc.update("update users set status = 'DELETED' where id = ?", oldId);
        } else {
            withdrawals.withdraw(oldId);
        }
        long membersBefore = users.count();
        gate.meetAfter("findByAppleId");

        List<MockHttpServletResponse> responses = sendAtOnce(
                webLogin(appleUserId, "web-secret"), mobileLogin(appleUserId, "app-secret"));

        assertThat(responses).extracting(MockHttpServletResponse::getStatus).containsExactly(302, 200);
        assertThat(responses.get(0).getRedirectedUrl()).startsWith("https://web.example.com/");
        long joinedId = memberId(responses.get(1));
        assertThat(joinedId).isNotEqualTo(oldId);
        assertThat(users.count()).isEqualTo(membersBefore + 1);
        assertThat(users.findById(oldId).orElseThrow().getAppleId()).isNull();
        assertThat(personalData.ownedRows(oldId)).allSatisfy((table, rows) -> assertThat(rows).as(table).isEmpty());
        assertThat(storedTokens()).containsExactlyInAnyOrder(
                WEB_CLIENT_ID + "=web-secret", MOBILE_CLIENT_ID + "=app-secret");
        assertThat(refreshTokens.findAll()).allSatisfy(token -> assertThat(token.getUser().getId()).isEqualTo(joinedId));
    }

    @Test
    void differentAppleAccountsWithSameEmailAtOnceCreateTwoMembers() throws Exception {
        gate.meetAfter("findByAppleId");

        List<MockHttpServletResponse> responses = sendAtOnce(
                mobileLogin(appleUserId, "app-secret-1"), mobileLogin(appleUserId + ".other", "app-secret-2"));

        assertThat(responses).extracting(MockHttpServletResponse::getStatus).containsExactly(200, 200);
        assertThat(users.findAll()).hasSize(2)
                .extracting(member -> emailEncryptor.decrypt(member.getEmail())).containsOnly(email);
        assertThat(responses).extracting(AppleLoginRaceMySqlTest::memberId).doesNotHaveDuplicates();
        assertThat(storedTokens()).containsExactlyInAnyOrder(
                MOBILE_CLIENT_ID + "=app-secret-1", MOBILE_CLIENT_ID + "=app-secret-2");
        assertThat(gate.memberLookups()).as("재시도 없이 한 번씩 조회").isEqualTo(2);
    }

    /** 암호화한 토큰이 컬럼 길이를 넘으면 unique 제약과 같은 DataIntegrityViolationException이 난다. */
    @Test
    void nonUniqueStorageFailureIsBadGatewayWithoutRetry(CapturedOutput output) throws Exception {
        MockHttpServletResponse response = send(mobileLogin(appleUserId, "app-secret".repeat(120)));

        assertThat(response.getStatus()).isEqualTo(502);
        assertThat(gate.memberLookups()).isEqualTo(1);
        assertThat(tokenExchanges).hasValue(1);
        assertThat(users.count()).as("함께 저장하던 회원도 롤백").isZero();
        assertThat(output).contains("DataIntegrityViolationException").doesNotContain("app-secret");
    }

    /** 회원 조회 3번은 두 요청의 첫 시도와 충돌한 요청의 재시도다. */
    private void assertRetriedOnceWithoutCallingAppleAgain() {
        assertThat(gate.memberLookups()).as("회원 조회").isEqualTo(3);
        assertThat(tokenExchanges).as("Apple 토큰 교환").hasValue(2);
    }

    private List<MockHttpServletResponse> sendAtOnce(
            MockHttpServletRequestBuilder firstRequest, MockHttpServletRequestBuilder secondRequest) throws Exception {
        CompletableFuture<MockHttpServletResponse> first = CompletableFuture.supplyAsync(() -> send(firstRequest), executor);
        CompletableFuture<MockHttpServletResponse> second = CompletableFuture.supplyAsync(() -> send(secondRequest), executor);
        return List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS));
    }

    private MockHttpServletResponse send(MockHttpServletRequestBuilder request) {
        try {
            return mvc.perform(request).andReturn().getResponse();
        } catch (Exception e) {
            throw new IllegalStateException("Apple 로그인 요청 실패", e);
        }
    }

    private MockHttpServletRequestBuilder mobileLogin(String appleUserId, String refreshToken) throws Exception {
        return post("/api/oauth/apple/mobile").contentType(MediaType.APPLICATION_JSON).content("""
                {"identityToken":"%s","authorizationCode":"%s","nonce":"%s"}
                """.formatted(identityToken(MOBILE_CLIENT_ID, HASHED_NONCE, appleUserId),
                issueCode(MOBILE_CLIENT_ID, appleUserId, refreshToken), NONCE));
    }

    private MockHttpServletRequestBuilder webLogin(String appleUserId, String refreshToken) throws Exception {
        return post("/api/oauth/apple/callback").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .param("code", issueCode(WEB_CLIENT_ID, appleUserId, refreshToken))
                .param("id_token", identityToken(WEB_CLIENT_ID, NONCE, appleUserId)).param("state", "test-state")
                .cookie(new Cookie("giut_apple_oauth_state", "test-state"), new Cookie("giut_apple_oauth_nonce", NONCE));
    }

    /** 이 코드로 교환하면 받을 Apple 응답을 등록한다. */
    private String issueCode(String clientId, String appleUserId, String refreshToken) throws Exception {
        String code = "code-" + tokenResponsesByCode.size();
        tokenResponsesByCode.put(code, "{\"id_token\":\"%s\",\"refresh_token\":\"%s\"}"
                .formatted(identityToken(clientId, null, appleUserId), refreshToken));
        return code;
    }

    private String appleResponse(ClientRequest request) {
        if (!TOKEN_URL.equals(request.url().toString())) {
            return new JWKSet(signingKey.toPublicJWK()).toString();
        }
        tokenExchanges.incrementAndGet();
        var sent = new MockClientHttpRequest(request.method(), request.url());
        request.writeTo(sent, ExchangeStrategies.withDefaults()).block();
        String code = Arrays.stream(sent.getBodyAsString().block().split("&"))
                .filter(field -> field.startsWith("code=")).findFirst().orElseThrow().substring("code=".length());
        return tokenResponsesByCode.get(code);
    }

    private String identityToken(String audience, String nonce, String appleUserId) throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer("https://appleid.apple.com").audience(audience).subject(appleUserId)
                .claim("email", email).claim("nonce", nonce)
                .expirationTime(Date.from(Instant.now().plusSeconds(600)))
                .build();
        SignedJWT jwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(signingKey.getKeyID()).build(), claims);
        jwt.sign(new RSASSASigner(signingKey));
        return jwt.serialize();
    }

    private static long memberId(MockHttpServletResponse response) {
        try {
            return JsonParser.parseString(response.getContentAsString()).getAsJsonObject().get("id").getAsLong();
        } catch (Exception e) {
            throw new IllegalStateException("로그인 응답에 회원 ID가 없다", e);
        }
    }

    /** 저장된 행마다 "client ID=토큰 원문". */
    private List<String> storedTokens() {
        var decryptor = new AesBytesEncryptor(
                new SecretKeySpec(Base64.getDecoder().decode(MobileAppleAuthTest.ENCRYPTION_KEY), "AES"),
                CipherAlgorithm.GCM.defaultIvGenerator(), CipherAlgorithm.GCM);
        return refreshTokens.findAll().stream().map((AppleRefreshToken stored) -> stored.getClientId() + "=" + new String(
                decryptor.decrypt(Base64.getDecoder().decode(stored.getEncryptedToken())), StandardCharsets.UTF_8)).toList();
    }

    /** 지정한 조회의 처음 두 호출이 결과를 받은 뒤 서로를 기다리게 하고, 회원 조회 횟수를 센다. */
    static class RaceGate {
        private final AtomicInteger arrivals = new AtomicInteger();
        private final AtomicInteger memberLookups = new AtomicInteger();
        private final CyclicBarrier barrier = new CyclicBarrier(2);
        private volatile String meetingQuery;

        void meetAfter(String query) {
            meetingQuery = query;
        }

        void disarm() {
            meetingQuery = null;
            arrivals.set(0);
            memberLookups.set(0);
            barrier.reset();
        }

        int memberLookups() {
            return memberLookups.get();
        }

        void onQueryFinished(String query) {
            if (query.equals("findByAppleId")) {
                memberLookups.incrementAndGet();
            }
            if (!query.equals(meetingQuery) || arrivals.incrementAndGet() > 2) {
                return;
            }
            try {
                barrier.await(10, TimeUnit.SECONDS);
            } catch (Exception e) {
                throw new IllegalStateException("두 요청이 " + query + " 뒤에서 만나지 못했다", e);
            }
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class RaceConfiguration {
        @Bean
        RaceGate raceGate() {
            return new RaceGate();
        }

        /** Spring Data 저장소는 Mockito spy로 실제 메서드를 부를 수 없어, 실제 빈을 감싸는 프록시로 끼운다. */
        @Bean
        static BeanPostProcessor gatedRepositories(ObjectProvider<RaceGate> gate) {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String beanName) {
                    if (bean instanceof UserRepository) {
                        return gated(bean, UserRepository.class);
                    }
                    if (bean instanceof AppleRefreshTokenRepository) {
                        return gated(bean, AppleRefreshTokenRepository.class);
                    }
                    return bean;
                }

                private Object gated(Object repository, Class<?> type) {
                    return Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) -> {
                        try {
                            Object result = method.invoke(repository, args);
                            gate.getObject().onQueryFinished(method.getName());
                            return result;
                        } catch (InvocationTargetException e) {
                            throw e.getCause();
                        }
                    });
                }
            };
        }
    }
}
