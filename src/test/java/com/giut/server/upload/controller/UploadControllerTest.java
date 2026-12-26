package com.giut.server.upload.controller;

import com.giut.server.auth.security.JwtAccessDeniedHandler;
import com.giut.server.auth.security.JwtAuthenticationEntryPoint;
import com.giut.server.auth.security.JwtProvider;
import com.giut.server.global.alert.DiscordAlertService;
import com.giut.server.global.config.SecurityConfig;
import com.giut.server.global.exception.GlobalExceptionHandler;
import com.giut.server.upload.config.UploadConfig;
import com.giut.server.upload.service.UploadRateLimiter;
import com.giut.server.upload.service.UploadService;
import com.giut.server.user.entity.User;
import com.giut.server.user.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.util.Base64;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 실제 보안 필터를 거쳐 응답 코드를 확인한다. 가짜 AWS 키로 서명만 하고 S3에는 요청하지 않는다. */
class UploadControllerTest {

    private static final String URL = "/api/uploads/presigned-url";
    private static final String VALID_BODY = """
            {"purpose":"PROFILE","contentType":"image/jpeg","fileSize":5242880}""";

    private AnnotationConfigWebApplicationContext context;

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        context.close();
    }

    @Test
    void verifiedMemberReceivesUploadUrl() throws Exception {
        start("giut-test-images", "cdn.example.com");

        request(VALID_BODY, "verified")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.uploadUrl").value(
                        startsWith("https://giut-test-images.s3.ap-northeast-2.amazonaws.com/profiles/")))
                .andExpect(jsonPath("$.imageUrl").value(
                        matchesPattern("https://cdn\\.example\\.com/profiles/[0-9a-f-]{36}\\.jpg")))
                .andExpect(jsonPath("$.expiresInSeconds").value(300));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
            "{\"purpose\":\"PROFILE\",\"contentType\":\"image/gif\",\"fileSize\":1000}   | JPEG, PNG, WebP 이미지만 올릴 수 있습니다.",
            "{\"purpose\":\"PROFILE\",\"contentType\":\"image/jpeg\",\"fileSize\":5242881} | 이미지는 5MB 이하여야 합니다.",
            "{\"purpose\":\"UNKNOWN\",\"contentType\":\"image/jpeg\",\"fileSize\":1000}  | 요청 본문이 올바르지 않습니다.",
            "{\"contentType\":\"image/jpeg\",\"fileSize\":1000}                       | 이미지 용도는 필수입니다.",
            "{\"purpose\":\"PROFILE\",\"fileSize\":1000}                              | 이미지 형식은 필수입니다.",
            "{\"purpose\":\"PROFILE\",\"contentType\":\"image/jpeg\"}                 | 파일 크기는 필수입니다."
    })
    void invalidRequestsReturn400(String body, String message) throws Exception {
        start("giut-test-images", "cdn.example.com");

        expectError(request(body, "verified"), 400, message);
    }

    @ParameterizedTest
    @CsvSource({
            "anonymous, 401, 인증이 필요합니다.",
            "unverified, 403, 학교 이메일 인증 후 이용할 수 있습니다."
    })
    void requiresLoginAndSchoolVerification(String viewer, int code, String message) throws Exception {
        start("giut-test-images", "cdn.example.com");

        expectError(request(VALID_BODY, viewer), code, message);
    }

    @ParameterizedTest
    @CsvSource({"'', cdn.example.com", "giut-test-images, ''"})
    void missingBucketOrDomainReturns503(String bucket, String domain) throws Exception {
        start(bucket, domain);

        expectError(request(VALID_BODY, "verified"), 503, "이미지 업로드가 설정되지 않았습니다.");
    }

    @Test
    void thirtyFirstUploadReturns429WithoutCountingRejectedRequests() throws Exception {
        start("giut-test-images", "cdn.example.com");
        String portfolioBody = VALID_BODY.replace("PROFILE", "PORTFOLIO");

        for (int i = 0; i < 31; i++) {
            request(VALID_BODY.replace("image/jpeg", "image/gif"), "verified").andExpect(status().isBadRequest());
            request(VALID_BODY.replace("5242880", "5242881"), "verified").andExpect(status().isBadRequest());
            request(VALID_BODY, "unverified").andExpect(status().isForbidden());
        }
        for (int i = 0; i < 15; i++) {
            request(VALID_BODY, "verified").andExpect(status().isOk());
            request(portfolioBody, "verified").andExpect(status().isOk());
        }

        for (String body : List.of(VALID_BODY, portfolioBody)) {
            ResultActions blocked = request(body, "verified");
            expectError(blocked, 429, "사진은 24시간에 30장까지 올릴 수 있습니다. 나중에 다시 시도해 주세요.");
            assertThat(Long.parseLong(blocked.andReturn().getResponse().getHeader("Retry-After")))
                    .isBetween(86_000L, 86_400L);
        }
        request(VALID_BODY, "verified", 43L).andExpect(status().isOk());
    }

    private void start(String bucket, String domain) {
        context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        TestPropertyValues.of(
                "app.upload.bucket=" + bucket,
                "app.upload.domain=" + domain,
                "jwt.secret=" + Base64.getEncoder().encodeToString(new byte[32]),
                "jwt.expiration-time=3600000",
                "jwt.refresh-expiration-time=1209600000"
        ).applyTo(context);
        context.register(TestConfig.class);
        context.refresh();
    }

    private ResultActions request(String body, String viewer) throws Exception {
        return request(body, viewer, 42L);
    }

    private ResultActions request(String body, String viewer, Long memberId) throws Exception {
        MockHttpServletRequestBuilder request = post(URL).servletPath(URL)
                .contentType(MediaType.APPLICATION_JSON).content(body);
        if (!"anonymous".equals(viewer)) {
            User user = User.createOAuthUser("student@example.com", "학생", User.OAuthProvider.KAKAO, "provider-id");
            ReflectionTestUtils.setField(user, "id", memberId);
            UserRepository users = context.getBean(UserRepository.class);
            when(users.findById(memberId)).thenReturn(Optional.of(user));
            when(users.existsByIdAndUniversityVerifiedAtIsNotNull(memberId)).thenReturn("verified".equals(viewer));
            when(users.findRequestUserStatus(memberId)).thenReturn(Optional.of(
                    new com.giut.server.auth.security.RequestUserStatus(memberId, user.getStatus(), user.getTokenVersion(),
                            "verified".equals(viewer) ? java.time.LocalDateTime.of(2020, 1, 1, 0, 0) : null)));
            request.header("Authorization", "Bearer " + context.getBean(JwtProvider.class).generateAccessToken(user));
        }
        return TestPropertyValues.of("aws.accessKeyId=test-access-key", "aws.secretAccessKey=test-secret-key")
                .applyToSystemProperties(() -> MockMvcBuilders.webAppContextSetup(context)
                        .apply(springSecurity()).build().perform(request));
    }

    private void expectError(ResultActions response, int code, String message) throws Exception {
        response.andExpect(status().is(code))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.message").value(message))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.length()").value(3));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @EnableWebSecurity
    @Import({SecurityConfig.class, JwtAuthenticationEntryPoint.class, JwtAccessDeniedHandler.class,
            GlobalExceptionHandler.class, UploadConfig.class, UploadRateLimiter.class,
            UploadService.class, UploadController.class})
    static class TestConfig {
        @Bean JwtProvider jwtProvider() { return new JwtProvider(); }
        @Bean UserRepository userRepository() { return mock(UserRepository.class); }
        @Bean DiscordAlertService discordAlertService() { return mock(DiscordAlertService.class); }
    }
}
