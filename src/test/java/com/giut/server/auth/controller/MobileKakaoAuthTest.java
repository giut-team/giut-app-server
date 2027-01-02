package com.giut.server.auth.controller;

import com.giut.server.auth.entity.LoginSession;
import com.giut.server.auth.repository.LoginSessionRepository;
import com.giut.server.auth.security.JwtProvider;
import com.giut.server.global.alert.RequestSteps;
import com.giut.server.user.entity.User;
import com.giut.server.user.repository.UserRepository;
import com.giut.server.user.service.UserEmailEncryptor;
import com.google.gson.JsonParser;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:giut_mobile_auth;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.flyway.enabled=false",
        "spring.jpa.show-sql=false", "jwt.secret=" + MobileKakaoAuthTest.JWT_SECRET,
        "jwt.expiration-time=3600000", "jwt.refresh-expiration-time=1209600000",
        "KAKAO_APP_ID=1234", "app.oauth.success-redirect-uri=https://web.example.com/",
        "DISCORD_ALERT_WEBHOOK_URL=", "DISCORD_SLOW_API_WEBHOOK_URL=",
        "DISCORD_PROFILE_REPORT_WEBHOOK_URL=", "DISCORD_SLOW_API_ENABLED=false",
        // Apple 토큰 암호화 키가 없어도 카카오 로그인은 된다.
        "apple.token-encryption-key=",
        "DISCORD_PROFILE_REPORT_ENABLED=false",
        "logging.level.org.hibernate.SQL=OFF", "logging.level.org.hibernate.orm.jdbc.bind=OFF"
})
class MobileKakaoAuthTest {

    static final String JWT_SECRET = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=";
    private static final String LOGIN = "/api/oauth/kakao/mobile";
    private static final String REFRESH = "/api/auth/refresh";
    private static final String TOKEN_INFO = "https://kapi.kakao.com/v1/user/access_token_info";
    private static final String USER_INFO = "https://kapi.kakao.com/v2/user/me";
    private static final String TOKEN_URL = "https://kauth.kakao.com/oauth/token";
    private static final String KAKAO_TOKEN = "test-kakao-token";
    private static final String KAKAO_USER = """
            {"id":1234567890123456789,"kakao_account":{"email":"student@example.com"},
             "properties":{"nickname":"학생"}}
            """;

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository users;
    @Autowired private UserEmailEncryptor emailEncryptor;
    @Autowired private LoginSessionRepository loginSessions;
    @Autowired private JwtProvider jwt;
    @MockitoBean private ExchangeFunction exchange;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @AfterEach
    void cleanUp() {
        users.deleteAll();
    }

    @Test
    void webAndMobileShareOneAccountAndMobileCanRefreshItsSession() throws Exception {
        stubKakao(HttpMethod.POST, TOKEN_URL, null, HttpStatus.OK, "{\"access_token\":\"" + KAKAO_TOKEN + "\"}");
        stubKakao(HttpMethod.GET, TOKEN_INFO, KAKAO_TOKEN, HttpStatus.OK,
                "{\"app_id\":1234,\"expires_in\":3600,\"id\":1234567890123456789}");
        stubKakao(HttpMethod.GET, USER_INFO, KAKAO_TOKEN, HttpStatus.OK, KAKAO_USER);

        var start = mvc.perform(get("/api/oauth/kakao/authorization"))
                .andExpect(status().isFound()).andReturn().getResponse();
        var state = start.getCookie("giut_kakao_oauth_state");
        assertThat(state).isNotNull();
        var callback = mvc.perform(get("/api/oauth/kakao/callback")
                        .param("code", "web-code").param("state", state.getValue()).cookie(state))
                .andExpect(status().isFound())
                .andExpect(header().string(HttpHeaders.LOCATION, "https://web.example.com/"))
                .andReturn().getResponse();
        String webAccessToken = callback.getCookie("giut_access_token").getValue();

        MvcResult mobile = mvc.perform(mobileLoginRequest())
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
                .andExpect(jsonPath("$.id").value(jwt.getUserIdAsLong(webAccessToken)))
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andReturn();
        assertThat(users.count()).isEqualTo(1);
        assertThat(loginSessions.count()).as("웹과 앱 로그인 기록").isEqualTo(2);

        String mobileAccessToken = responseField(mobile, "accessToken");
        String refreshToken = responseField(mobile, "refreshToken");
        assertThat(jwt.getTokenType(mobileAccessToken)).isEqualTo("access");

        MvcResult refreshed = mvc.perform(refreshRequest(refreshToken))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.refreshToken").isString())
                .andReturn();
        String accessToken = responseField(refreshed, "accessToken");
        assertThat(jwt.getUserIdAsLong(accessToken)).isEqualTo(jwt.getUserIdAsLong(webAccessToken));
        String newRefreshToken = responseField(refreshed, "refreshToken");
        mvc.perform(refreshRequest(newRefreshToken)).andExpect(status().isOk());
        mvc.perform(get("/api/members/university-email/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk());
        mvc.perform(post("/api/auth/logout").header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isNoContent());
        mvc.perform(refreshRequest(newRefreshToken)).andExpect(status().isUnauthorized());
    }

    @Test
    void createsKakaoAccountOnFirstMobileLogin() throws Exception {
        stubKakao(HttpMethod.GET, TOKEN_INFO, KAKAO_TOKEN, HttpStatus.OK,
                "{\"app_id\":1234,\"expires_in\":3600,\"id\":1234567890123456789}");
        stubKakao(HttpMethod.GET, USER_INFO, KAKAO_TOKEN, HttpStatus.OK, KAKAO_USER);

        mvc.perform(mobileLoginRequest()).andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("student@example.com"))
                .andExpect(jsonPath("$.refreshToken").isString());
        assertThat(users.findByKakaoId("1234567890123456789")).get().satisfies(user -> {
            assertThat(user.getEmail()).as("원문은 저장하지 않는다").doesNotContain("@");
            assertThat(emailEncryptor.decrypt(user.getEmail())).isEqualTo("student@example.com");
        });
    }

    @ParameterizedTest
    @EnumSource(value = User.Status.class, names = {"ACTIVE", "DELETED"}, mode = EnumSource.Mode.EXCLUDE)
    void inactiveMemberIsUnauthorizedWithoutCreatingAnother(User.Status inactive) throws Exception {
        User member = User.createOAuthUser(
                "student@example.com", "학생", User.OAuthProvider.KAKAO, "1234567890123456789");
        ReflectionTestUtils.setField(member, "status", inactive);
        users.saveAndFlush(member);
        stubKakao(HttpMethod.GET, TOKEN_INFO, KAKAO_TOKEN, HttpStatus.OK,
                "{\"app_id\":1234,\"expires_in\":3600,\"id\":1234567890123456789}");
        stubKakao(HttpMethod.GET, USER_INFO, KAKAO_TOKEN, HttpStatus.OK, KAKAO_USER);

        mvc.perform(mobileLoginRequest()).andExpect(status().isUnauthorized());
        assertThat(users.count()).isEqualTo(1);
    }

    @ParameterizedTest
    @CsvSource({
            "200, '{\"app_id\":9876,\"expires_in\":3600,\"id\":123}', 401",
            "200, '{\"app_id\":1234,\"expires_in\":0,\"id\":123}', 401",
            "401, '{\"code\":-401}', 401",
            "400, '{\"code\":-2}', 401",
            "400, '{\"code\":-1}', 502",
            "400, 'not-json', 502",
            "200, '{\"expires_in\":3600,\"id\":123}', 502",
            "500, '{}', 502"
    })
    void rejectsInvalidKakaoTokenOrUpstreamError(int upstreamStatus, String body, int expectedStatus) throws Exception {
        stubKakao(HttpMethod.GET, TOKEN_INFO, KAKAO_TOKEN, HttpStatus.valueOf(upstreamStatus), body);

        mvc.perform(mobileLoginRequest())
                .andExpect(status().is(expectedStatus));
        assertThat(users.count()).isZero();
    }

    @Test
    void recordsLoginStepsInOrderIncludingTheFailedOne() throws Exception {
        stubKakao(HttpMethod.GET, TOKEN_INFO, KAKAO_TOKEN, HttpStatus.OK,
                "{\"app_id\":1234,\"expires_in\":3600,\"id\":1234567890123456789}");
        stubKakao(HttpMethod.GET, USER_INFO, KAKAO_TOKEN, HttpStatus.OK, KAKAO_USER);
        MvcResult success = mvc.perform(mobileLoginRequest()).andExpect(status().isOk()).andReturn();
        assertThat(RequestSteps.of(success.getRequest())).extracting(RequestSteps.Step::name)
                .containsExactly("토큰 확인", "사용자 정보", "회원 처리");

        stubKakao(HttpMethod.GET, USER_INFO, KAKAO_TOKEN, HttpStatus.INTERNAL_SERVER_ERROR, "{}");
        MvcResult failure = mvc.perform(mobileLoginRequest()).andExpect(status().isBadGateway()).andReturn();
        assertThat(RequestSteps.of(failure.getRequest())).extracting(RequestSteps.Step::name)
                .containsExactly("토큰 확인", "사용자 정보");
    }

    @Test
    void rejectsBlankTokensAndKeepsOtherRefreshMethodsProtected() throws Exception {
        mvc.perform(post(LOGIN).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        mvc.perform(refreshRequest(" ")).andExpect(status().isBadRequest());
        mvc.perform(get(REFRESH)).andExpect(status().isUnauthorized());
        mvc.perform(post(REFRESH + "/other")).andExpect(status().isUnauthorized());
        verifyNoInteractions(exchange);
    }

    @Test
    void rejectsExpiredAccessAndWithdrawnUserTokensAtRefresh() throws Exception {
        User student = users.saveAndFlush(User.createOAuthUser(
                "student@example.com", "학생", User.OAuthProvider.KAKAO, "kakao-42"));
        String expiredRefresh = Jwts.builder().subject(student.getId().toString()).claim("type", "refresh")
                .expiration(Date.from(Instant.now().minusSeconds(60)))
                .signWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(JWT_SECRET))).compact();
        mvc.perform(refreshRequest(expiredRefresh)).andExpect(status().isUnauthorized());
        mvc.perform(refreshRequest(jwt.generateAccessToken(student))).andExpect(status().isUnauthorized());
        mvc.perform(refreshRequest("invalid-jwt")).andExpect(status().isUnauthorized());

        // 로그인을 기록하기 전에 발급한 토큰
        mvc.perform(refreshRequest(jwt.generateRefreshToken(student))).andExpect(status().isUnauthorized());

        String refreshToken = loginRefreshToken(student);
        student.withdraw();
        users.saveAndFlush(student);
        mvc.perform(refreshRequest(refreshToken)).andExpect(status().isUnauthorized());
    }

    @Test
    void refreshesAppleMemberAccessToken() throws Exception {
        User apple = users.saveAndFlush(User.createOAuthUser(
                "apple@example.com", "애플", User.OAuthProvider.APPLE, "apple-sub-42"));
        mvc.perform(refreshRequest(loginRefreshToken(apple)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tokenType").value("Bearer"));
    }

    @Test
    void rejectsAdministratorRefreshToken() throws Exception {
        User admin = users.saveAndFlush(User.createAdmin("admin@example.com", "hash", "관리자"));
        mvc.perform(refreshRequest(jwt.generateRefreshToken(admin))).andExpect(status().isUnauthorized());
    }

    /** 로그인 기록이 있는 리프레시 토큰. */
    private String loginRefreshToken(User user) {
        Instant now = Instant.now();
        return jwt.generateRefreshToken(user, loginSessions.save(LoginSession.start(user, now, now.plusSeconds(3600))));
    }

    private MockHttpServletRequestBuilder mobileLoginRequest() {
        return post(LOGIN).contentType(MediaType.APPLICATION_JSON)
                .content("{\"kakaoAccessToken\":\"" + KAKAO_TOKEN + "\"}");
    }

    private MockHttpServletRequestBuilder refreshRequest(String refreshToken) {
        return post(REFRESH).contentType(MediaType.APPLICATION_JSON)
                .content("{\"refreshToken\":\"" + refreshToken + "\"}");
    }

    private String responseField(MvcResult result, String field) throws Exception {
        return JsonParser.parseString(result.getResponse().getContentAsString()).getAsJsonObject().get(field).getAsString();
    }

    private void stubKakao(HttpMethod method, String url, String bearer, HttpStatus status, String body) {
        when(exchange.exchange(argThat(request -> request != null && method.equals(request.method())
                && url.equals(request.url().toString())
                && (bearer == null || ("Bearer " + bearer).equals(request.headers().getFirst(HttpHeaders.AUTHORIZATION))))))
                .thenAnswer(invocation -> Mono.just(ClientResponse.create(status)
                        .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE).body(body).build()));
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class KakaoClientConfiguration {
        @Bean
        @Primary
        WebClient kakaoTestWebClient(ExchangeFunction exchange) {
            return WebClient.builder().exchangeFunction(exchange).build();
        }
    }
}
