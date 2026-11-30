package com.giut.server.auth.controller;

import com.giut.server.user.entity.User;
import com.giut.server.user.repository.UserRepository;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 웹 카카오 로그인: 인가 코드를 카카오 토큰으로 바꾸고 사용자 정보를 받아 기웃 JWT 쿠키를 발급한다.
 * 카카오 서버 대신 WebClient의 ExchangeFunction을 바꿔 끼운다.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:giut_kakao_web_login;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.flyway.enabled=false",
        "spring.jpa.show-sql=false", "jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "jwt.expiration-time=3600000", "jwt.refresh-expiration-time=1209600000",
        "app.oauth.success-redirect-uri=https://web.example.com/",
        "DISCORD_ALERT_WEBHOOK_URL=", "DISCORD_SLOW_API_WEBHOOK_URL=",
        "DISCORD_PROFILE_REPORT_WEBHOOK_URL=", "DISCORD_SLOW_API_ENABLED=false",
        "DISCORD_PROFILE_REPORT_ENABLED=false",
        "logging.level.org.hibernate.SQL=OFF", "logging.level.org.hibernate.orm.jdbc.bind=OFF"
})
class KakaoWebLoginTest {

    private static final String TOKEN_URL = "https://kauth.kakao.com/oauth/token";
    private static final String USER_INFO = "https://kapi.kakao.com/v2/user/me";
    private static final String KAKAO_TOKEN = "test-kakao-token";

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository users;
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
    void callbackCreatesKakaoUserAndWritesLoginCookies() throws Exception {
        stubKakao(HttpMethod.POST, TOKEN_URL, HttpStatus.OK, "{\"access_token\":\"" + KAKAO_TOKEN + "\"}");
        stubKakao(HttpMethod.GET, USER_INFO, HttpStatus.OK, """
                {"id":1234567890123456789,"kakao_account":{"email":"student@example.com"},
                 "properties":{"nickname":"학생"}}
                """);

        var response = mvc.perform(callbackRequest())
                .andExpect(status().isFound())
                .andExpect(header().string(HttpHeaders.LOCATION, "https://web.example.com/"))
                .andReturn().getResponse();

        assertThat(response.getCookie("giut_access_token")).isNotNull();
        assertThat(response.getCookie("giut_refresh_token")).isNotNull();
        assertThat(users.findByOauthProviderAndOauthProviderId(User.OAuthProvider.KAKAO, "1234567890123456789"))
                .isPresent();
    }

    @Test
    void kakaoTokenFailureReturnsBadGatewayWithoutCreatingUser() throws Exception {
        stubKakao(HttpMethod.POST, TOKEN_URL, HttpStatus.BAD_REQUEST, "{\"error_code\":\"KOE320\"}");

        mvc.perform(callbackRequest()).andExpect(status().isBadGateway());
        assertThat(users.count()).isZero();
    }

    private MockHttpServletRequestBuilder callbackRequest() throws Exception {
        Cookie state = mvc.perform(get("/api/oauth/kakao/authorization"))
                .andExpect(status().isFound())
                .andReturn().getResponse().getCookie("giut_kakao_oauth_state");
        assertThat(state).isNotNull();
        return get("/api/oauth/kakao/callback").param("code", "web-code").param("state", state.getValue()).cookie(state);
    }

    private void stubKakao(HttpMethod method, String url, HttpStatus status, String body) {
        when(exchange.exchange(argThat(request -> request != null && method.equals(request.method())
                && url.equals(request.url().toString()))))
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
