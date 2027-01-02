package com.giut.server.auth.controller;

import com.giut.server.auth.entity.AppleRefreshToken;
import com.giut.server.auth.repository.AppleRefreshTokenRepository;
import com.giut.server.auth.repository.LoginSessionRepository;
import com.giut.server.auth.service.AppleClientSecretProvider;
import com.giut.server.global.alert.RequestSteps;
import com.giut.server.user.entity.User;
import com.giut.server.user.repository.UserRepository;
import com.giut.server.user.service.UserEmailEncryptor;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.reactive.MockClientHttpRequest;
import org.springframework.security.crypto.encrypt.AesBytesEncryptor;
import org.springframework.security.crypto.encrypt.AesBytesEncryptor.CipherAlgorithm;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.ExchangeStrategies;
import reactor.core.publisher.Mono;

import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 모바일 Apple 로그인: 앱이 보낸 토큰과 교환한 토큰을 앱 client ID로 검증하고 기웃 토큰을 JSON으로 준다. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:giut_mobile_apple_auth;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.flyway.enabled=false",
        "spring.jpa.show-sql=false", "jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "jwt.expiration-time=3600000", "jwt.refresh-expiration-time=1209600000",
        "app.oauth.success-redirect-uri=https://web.example.com/",
        "apple.token-encryption-key=" + MobileAppleAuthTest.ENCRYPTION_KEY,
        "apple.client-id=store.giut.test", "apple.redirect-uri=https://api.example.com/api/oauth/apple/callback",
        "DISCORD_ALERT_WEBHOOK_URL=", "DISCORD_SLOW_API_WEBHOOK_URL=",
        "DISCORD_PROFILE_REPORT_WEBHOOK_URL=", "DISCORD_SLOW_API_ENABLED=false",
        "DISCORD_PROFILE_REPORT_ENABLED=false",
        "app.ai-extraction.jobs.worker-enabled=false", "app.push.worker-enabled=false",
        "logging.level.org.hibernate.SQL=OFF", "logging.level.org.hibernate.orm.jdbc.bind=OFF"
})
@Import(AppleWebLoginTest.AppleClientConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class MobileAppleAuthTest {

    /** 테스트용 가짜 키: "0123456789abcdef0123456789abcdef" */
    static final String ENCRYPTION_KEY = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";
    private static final String LOGIN = "/api/oauth/apple/mobile";
    private static final String KEYS_URL = "https://appleid.apple.com/auth/keys";
    private static final String TOKEN_URL = "https://appleid.apple.com/auth/token";
    private static final String WEB_CLIENT_ID = "store.giut.test";
    private static final String MOBILE_CLIENT_ID = "com.giut.app";
    private static final String NONCE = "test-nonce";
    /** 앱이 Apple에 넘기는 값: NONCE의 SHA-256 소문자 hex. */
    private static final String HASHED_NONCE = "ed04c4e9ea6c49cf9ceb39098787c5b9842524f96b07ef45305476a11caec9b4";
    private static final String OTHER_HASHED_NONCE = "0".repeat(64);
    private static final String APPLE_USER_ID = "001234.apple-user.0001";
    private static final String EMAIL = "student@privaterelay.appleid.com";

    private static RSAKey signingKey;

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository users;
    @Autowired private UserEmailEncryptor emailEncryptor;
    @Autowired private AppleRefreshTokenRepository refreshTokens;
    @Autowired private LoginSessionRepository loginSessions;
    @Autowired private AppleWebLoginTest.FreshAppleJwkSource appleJwkSource;
    @MockitoBean private ExchangeFunction exchange;
    @MockitoBean private AppleClientSecretProvider clientSecretProvider;

    private MockMvc mvc;

    @BeforeAll
    static void createSigningKey() throws Exception {
        signingKey = new RSAKeyGenerator(2048).keyID("test-kid").generate();
    }

    @BeforeEach
    void setUp() throws Exception {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        when(clientSecretProvider.createClientSecret(WEB_CLIENT_ID)).thenReturn("web-client-secret");
        when(clientSecretProvider.createClientSecret(MOBILE_CLIENT_ID)).thenReturn("mobile-client-secret");
        appleJwkSource.reset();
        stubApple(HttpMethod.GET, KEYS_URL, HttpStatus.OK, new JWKSet(signingKey.toPublicJWK()).toString());
    }

    @AfterEach
    void cleanUp() {
        refreshTokens.deleteAll();
        users.deleteAll();
    }

    @Test
    void createsMemberFromAppleTokenAndIssuesRefreshableTokens() throws Exception {
        stubAppleToken(HttpStatus.OK, tokenResponse(validExchangedToken()));

        JsonObject login = JsonParser.parseString(mvc.perform(mobileLoginRequest(validAppToken()))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
                .andExpect(jsonPath("$.email").value(EMAIL))
                .andExpect(jsonPath("$.nickname").value("홍길동"))
                .andExpect(jsonPath("$.role").value("STUDENT"))
                .andExpect(jsonPath("$.accessToken").isString())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andReturn().getResponse().getContentAsString()).getAsJsonObject();

        assertThat(users.findAll()).singleElement().satisfies(user -> {
            assertThat(user.getId()).isEqualTo(login.get("id").getAsLong());
            assertThat(user.getOauthProvider()).isEqualTo(User.OAuthProvider.APPLE);
            assertThat(user.getOauthProviderId()).isEqualTo(APPLE_USER_ID);
            assertThat(user.getEmail()).as("원문은 저장하지 않는다").doesNotContain("@");
            assertThat(emailEncryptor.decrypt(user.getEmail())).isEqualTo(EMAIL);
            assertThat(user.getNickname()).isEqualTo("홍길동");
        });
        assertThat(exchangeForm().split("&"))
                .contains("client_id=" + MOBILE_CLIENT_ID, "client_secret=mobile-client-secret", "code=apple-code")
                .noneMatch(field -> field.startsWith("redirect_uri"));
        mvc.perform(post("/api/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + login.get("refreshToken").getAsString() + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isString());
    }

    @Test
    void webMemberLogsInToTheSameAccountOnMobile() throws Exception {
        stubAppleToken(HttpStatus.OK, tokenResponse(identityToken(WEB_CLIENT_ID, null, APPLE_USER_ID, 600)));
        mvc.perform(webCallbackRequest(identityToken(WEB_CLIENT_ID, NONCE, APPLE_USER_ID, 600)))
                .andExpect(status().isFound());
        Long webUserId = users.findByAppleId(APPLE_USER_ID)
                .orElseThrow().getId();

        stubAppleToken(HttpStatus.OK, tokenResponse(validExchangedToken()));
        mvc.perform(mobileLoginRequest(validAppToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(webUserId));
        assertThat(users.count()).isEqualTo(1);
        assertThat(loginSessions.count()).as("웹과 앱 로그인 기록").isEqualTo(2);
    }

    @Test
    void webAndMobileKeepSeparateEncryptedRefreshTokensAndReloginReplacesOnlyItsOwn(CapturedOutput output) throws Exception {
        String responses = loginOnWeb("web-secret-1") + loginOnMobile("app-secret-1");
        assertThat(storedTokens()).isEqualTo(Map.of(WEB_CLIENT_ID, "web-secret-1", MOBILE_CLIENT_ID, "app-secret-1"));

        responses += loginOnMobile("app-secret-2");
        assertThat(storedTokens()).isEqualTo(Map.of(WEB_CLIENT_ID, "web-secret-1", MOBILE_CLIENT_ID, "app-secret-2"));

        responses += loginOnWeb("web-secret-2");
        assertThat(storedTokens()).isEqualTo(Map.of(WEB_CLIENT_ID, "web-secret-2", MOBILE_CLIENT_ID, "app-secret-2"));
        assertThat(refreshTokens.findAll()).extracting(AppleRefreshToken::getEncryptedToken)
                .noneMatch(stored -> stored.contains("secret"));
        assertThat(responses + output).doesNotContain("web-secret", "app-secret", ENCRYPTION_KEY);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", ",\"refresh_token\":\"\""})
    void loginWithoutRefreshTokenKeepsTheStoredOne(String refreshTokenField) throws Exception {
        loginOnMobile("app-secret-1");

        stubAppleToken(HttpStatus.OK, "{\"id_token\":\"" + validExchangedToken() + "\"" + refreshTokenField + "}");
        mvc.perform(mobileLoginRequest(validAppToken())).andExpect(status().isOk());

        assertThat(storedTokens()).isEqualTo(Map.of(MOBILE_CLIENT_ID, "app-secret-1"));
    }

    @ParameterizedTest
    @EnumSource(value = User.Status.class, names = {"ACTIVE", "DELETED"}, mode = EnumSource.Mode.EXCLUDE)
    void inactiveMemberIsUnauthorizedWithoutChangingTheStoredRefreshToken(User.Status inactive) throws Exception {
        loginOnMobile("app-secret-1");
        User member = users.findAll().getFirst();
        ReflectionTestUtils.setField(member, "status", inactive);
        users.saveAndFlush(member);

        stubAppleToken(HttpStatus.OK, tokenResponse(validExchangedToken(), "app-secret-2"));
        mvc.perform(mobileLoginRequest(validAppToken())).andExpect(status().isUnauthorized());

        assertThat(storedTokens()).isEqualTo(Map.of(MOBILE_CLIENT_ID, "app-secret-1"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rejectedLogins")
    void rejectedAppleLoginIsUnauthorizedWithoutCreatingMember(
            String reason, String appToken, HttpStatus appleStatus, String appleBody) throws Exception {
        stubAppleToken(appleStatus, appleBody);

        mvc.perform(mobileLoginRequest(appToken)).andExpect(status().isUnauthorized());
        assertThat(users.count()).isZero();
    }

    /** 각 경우는 정상 로그인에서 한 가지만 다르다. */
    private static List<Arguments> rejectedLogins() throws Exception {
        String exchanged = tokenResponse(validExchangedToken());
        return List.of(
                arguments("앱 토큰의 aud가 웹 client ID",
                        identityToken(WEB_CLIENT_ID, HASHED_NONCE, APPLE_USER_ID, 600), HttpStatus.OK, exchanged),
                arguments("교환한 토큰의 aud가 웹 client ID", validAppToken(), HttpStatus.OK,
                        tokenResponse(identityToken(WEB_CLIENT_ID, null, APPLE_USER_ID, 600))),
                arguments("해시하지 않은 nonce",
                        identityToken(MOBILE_CLIENT_ID, NONCE, APPLE_USER_ID, 600), HttpStatus.OK, exchanged),
                arguments("다른 nonce",
                        identityToken(MOBILE_CLIENT_ID, OTHER_HASHED_NONCE, APPLE_USER_ID, 600), HttpStatus.OK, exchanged),
                arguments("만료된 토큰",
                        identityToken(MOBILE_CLIENT_ID, HASHED_NONCE, APPLE_USER_ID, -60), HttpStatus.OK, exchanged),
                arguments("두 토큰의 sub 불일치", validAppToken(), HttpStatus.OK,
                        tokenResponse(identityToken(MOBILE_CLIENT_ID, null, "001234.other-user.0002", 600))),
                arguments("JWT 형식이 아닌 토큰", "not-a-jwt", HttpStatus.OK, exchanged),
                arguments("Apple이 거절한 인가 코드", validAppToken(), HttpStatus.BAD_REQUEST, "{\"error\":\"invalid_grant\"}"));
    }

    @Test
    void recordsLoginStepsInOrderIncludingTheFailedOne() throws Exception {
        stubAppleToken(HttpStatus.OK, tokenResponse(validExchangedToken()));
        MvcResult success = mvc.perform(mobileLoginRequest(validAppToken())).andExpect(status().isOk()).andReturn();
        assertThat(RequestSteps.of(success.getRequest())).extracting(RequestSteps.Step::name)
                .containsExactly("ID 토큰 확인", "토큰 교환", "교환한 토큰 확인", "회원 처리");

        stubAppleToken(HttpStatus.BAD_REQUEST, "{\"error\":\"invalid_grant\"}");
        MvcResult failure = mvc.perform(mobileLoginRequest(validAppToken()))
                .andExpect(status().isUnauthorized()).andReturn();
        assertThat(RequestSteps.of(failure.getRequest())).extracting(RequestSteps.Step::name)
                .containsExactly("ID 토큰 확인", "토큰 교환");
    }

    /** 로그인 응답의 본문과 헤더. */
    private String loginOnMobile(String refreshToken) throws Exception {
        stubAppleToken(HttpStatus.OK, tokenResponse(validExchangedToken(), refreshToken));
        return responseText(mvc.perform(mobileLoginRequest(validAppToken())).andExpect(status().isOk()).andReturn());
    }

    private String loginOnWeb(String refreshToken) throws Exception {
        stubAppleToken(HttpStatus.OK,
                tokenResponse(identityToken(WEB_CLIENT_ID, null, APPLE_USER_ID, 600), refreshToken));
        return responseText(mvc.perform(webCallbackRequest(identityToken(WEB_CLIENT_ID, NONCE, APPLE_USER_ID, 600)))
                .andExpect(status().isFound()).andReturn());
    }

    private static String responseText(MvcResult result) throws Exception {
        var response = result.getResponse();
        return response.getContentAsString() + response.getHeaderNames().stream()
                .map(name -> name + response.getHeaders(name)).collect(Collectors.joining());
    }

    /** client ID별로 저장된 토큰의 원문. 같은 client ID가 두 행이면 toMap이 실패한다. */
    private Map<String, String> storedTokens() {
        var decryptor = new AesBytesEncryptor(new SecretKeySpec(Base64.getDecoder().decode(ENCRYPTION_KEY), "AES"),
                CipherAlgorithm.GCM.defaultIvGenerator(), CipherAlgorithm.GCM);
        return refreshTokens.findAll().stream().collect(Collectors.toMap(AppleRefreshToken::getClientId,
                stored -> new String(decryptor.decrypt(Base64.getDecoder().decode(stored.getEncryptedToken())),
                        StandardCharsets.UTF_8)));
    }

    /** 본문의 email은 쓰지 않는 값이다. 무시되는지 보려고 Apple 토큰과 다른 값을 넣는다. */
    private MockHttpServletRequestBuilder mobileLoginRequest(String identityToken) {
        return post(LOGIN).contentType(MediaType.APPLICATION_JSON).content("""
                {"identityToken":"%s","authorizationCode":"apple-code","nonce":"%s",
                 "givenName":"길동","familyName":"홍","email":"attacker@example.com"}
                """.formatted(identityToken, NONCE));
    }

    private MockHttpServletRequestBuilder webCallbackRequest(String identityToken) {
        return post("/api/oauth/apple/callback").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .param("code", "web-code").param("id_token", identityToken).param("state", "test-state")
                .cookie(new Cookie("giut_apple_oauth_state", "test-state"), new Cookie("giut_apple_oauth_nonce", NONCE));
    }

    private static String validAppToken() throws Exception {
        return identityToken(MOBILE_CLIENT_ID, HASHED_NONCE, APPLE_USER_ID, 600);
    }

    /** 인가 코드로 교환한 토큰에는 nonce가 없다. */
    private static String validExchangedToken() throws Exception {
        return identityToken(MOBILE_CLIENT_ID, null, APPLE_USER_ID, 600);
    }

    private static String identityToken(String audience, String nonce, String appleUserId, long expiresInSeconds)
            throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer("https://appleid.apple.com").audience(audience).subject(appleUserId)
                .claim("email", EMAIL).claim("nonce", nonce)
                .expirationTime(Date.from(Instant.now().plusSeconds(expiresInSeconds)))
                .build();
        SignedJWT jwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(signingKey.getKeyID()).build(), claims);
        jwt.sign(new RSASSASigner(signingKey));
        return jwt.serialize();
    }

    private static String tokenResponse(String identityToken) {
        return "{\"id_token\":\"" + identityToken + "\"}";
    }

    private static String tokenResponse(String identityToken, String refreshToken) {
        return "{\"id_token\":\"" + identityToken + "\",\"refresh_token\":\"" + refreshToken + "\"}";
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

    private void stubAppleToken(HttpStatus status, String body) {
        stubApple(HttpMethod.POST, TOKEN_URL, status, body);
    }

    private void stubApple(HttpMethod method, String url, HttpStatus status, String body) {
        when(exchange.exchange(argThat(request -> request != null && method.equals(request.method())
                && url.equals(request.url().toString()))))
                .thenAnswer(invocation -> Mono.just(ClientResponse.create(status)
                        .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE).body(body).build()));
    }
}
