package com.giut.server.auth.service;

import com.giut.server.auth.repository.LoginSessionRepository;
import com.giut.server.auth.security.JwtProvider;
import com.giut.server.user.repository.UserRepository;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 이미 쓴 리프레시 토큰이 다시 왔을 때 그 로그인만 끊기는지 확인한다. 휴대폰과 태블릿은 같은 회원의 두 로그인이다.
 * 갱신은 보안 필터부터 H2 커밋까지 실제로 실행하고, 시간은 기다리지 않고 기록의 시각을 과거로 옮긴다.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:giut_login_session;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.flyway.enabled=false",
        "spring.jpa.show-sql=false", "jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "jwt.expiration-time=3600000", "jwt.refresh-expiration-time=1209600000",
        "DISCORD_ALERT_WEBHOOK_URL=", "DISCORD_SLOW_API_WEBHOOK_URL=",
        "DISCORD_PROFILE_REPORT_WEBHOOK_URL=", "DISCORD_SLOW_API_ENABLED=false",
        "DISCORD_PROFILE_REPORT_ENABLED=false",
        "app.ai-extraction.jobs.worker-enabled=false", "app.push.worker-enabled=false",
        "logging.level.org.hibernate.SQL=OFF", "logging.level.org.hibernate.orm.jdbc.bind=OFF"
})
class LoginSessionPersistenceTest {

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository users;
    @Autowired private LoginSessionRepository sessions;
    @Autowired private LoginSessionService service;
    @Autowired private KakaoAccountService kakaoAccounts;
    @Autowired private JwtProvider jwt;
    @Autowired private JdbcTemplate jdbc;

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
    void previousTokenWithinFiveMinutesReturnsTokenThatKeepsWorking() throws Exception {
        String first = login();
        refreshed(first);
        minutesPassSinceRotation(first, 4);

        String retried = refreshed(first);

        refreshed(refreshed(retried));
    }

    /** 끊은 기록이 401 때문에 롤백되면 최신 토큰이 계속 갱신된다. */
    @Test
    void previousTokenAfterFiveMinutesEndsOnlyThatLoginEvenIfItWasRetried() throws Exception {
        String first = login();
        String tablet = login();
        String latest = refreshed(first);
        minutesPassSinceRotation(first, 4);
        refreshed(first);
        minutesPassSinceRotation(first, 1);

        refresh(first).andExpect(status().isUnauthorized());

        refresh(latest).andExpect(status().isUnauthorized());
        refreshed(refreshed(tablet));
    }

    @Test
    void tokenOlderThanPreviousEndsOnlyThatLoginWithinFiveMinutes() throws Exception {
        String first = login();
        String tablet = login();
        String latest = refreshed(refreshed(first));

        refresh(first).andExpect(status().isUnauthorized());

        refresh(latest).andExpect(status().isUnauthorized());
        refreshed(refreshed(tablet));
    }

    @Test
    void deletesOnlyExpiredSessions() {
        Long expired = sessionId(login());
        Long active = sessionId(login());
        jdbc.update("update login_sessions set expires_at = dateadd('SECOND', -1, created_at) where id = ?", expired);

        service.deleteExpired();

        assertThat(sessions.findAll()).singleElement()
                .satisfies(session -> assertThat(session.getId()).isEqualTo(active));
    }

    /** 카카오 검증이 끝난 뒤의 실제 로그인 처리. 부를 때마다 같은 회원이 새로 로그인한다. */
    private String login() {
        return kakaoAccounts.login(new KakaoUserInfo("kakao-1", "student@example.com", "학생")).getRefreshToken();
    }

    private String refreshed(String refreshToken) throws Exception {
        String body = refresh(refreshToken).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return JsonParser.parseString(body).getAsJsonObject().get("refreshToken").getAsString();
    }

    private ResultActions refresh(String refreshToken) throws Exception {
        return mvc.perform(post("/api/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                .content("{\"refreshToken\":\"" + refreshToken + "\"}"));
    }

    private void minutesPassSinceRotation(String refreshToken, int minutes) {
        jdbc.update("update login_sessions set rotated_at = dateadd('MINUTE', ?, rotated_at) where id = ?",
                -minutes, sessionId(refreshToken));
    }

    private Long sessionId(String refreshToken) {
        return jwt.readRefreshToken(refreshToken).sessionId();
    }
}
