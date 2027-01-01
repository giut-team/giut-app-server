package com.giut.server.auth.service;

import com.giut.server.auth.dto.response.LoginResponse;
import com.giut.server.auth.entity.AppleRefreshToken;
import com.giut.server.auth.entity.LoginSession;
import com.giut.server.auth.exception.AuthenticationFailedException;
import com.giut.server.auth.repository.AppleRefreshTokenRepository;
import com.giut.server.auth.security.JwtProvider;
import com.giut.server.bugreport.entity.BugReport;
import com.giut.server.bugreport.repository.BugReportRepository;
import com.giut.server.competition.entity.CompetitionVerificationLog;
import com.giut.server.competition.entity.DuplicateAuditCandidate;
import com.giut.server.competition.entity.DuplicateReview;
import com.giut.server.notification.entity.Notification;
import com.giut.server.notification.repository.NotificationRepository;
import com.giut.server.profile.entity.UserProfile;
import com.giut.server.profile.repository.UserProfileRepository;
import com.giut.server.user.entity.User;
import com.giut.server.user.entity.User.OAuthProvider;
import com.giut.server.user.repository.UserRecordRepository;
import com.giut.server.user.repository.UserRepository;
import com.giut.server.user.service.MailService;
import com.giut.server.user.service.UniversityEmailHasher;
import com.giut.server.user.service.UniversityEmailSendRateLimiter;
import com.google.gson.JsonParser;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.metamodel.EntityType;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.jpa.repository.Query;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 학교 이메일로 본인을 확인한 뒤 계정 연결. 보안 필터부터 H2 커밋까지 실제로 실행하고, 카카오·Apple 서버와 메일만 가짜다. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:giut_account_link;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.flyway.enabled=false",
        "spring.jpa.show-sql=false", "jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "jwt.expiration-time=3600000", "jwt.refresh-expiration-time=1209600000",
        "apple.token-encryption-key=dGVzdC1vbmx5LWFwcGxlLXRva2VuLWtleS0zMi1ieXQ=",
        "app.cors.allowed-origins=http://localhost:3000",
        "DISCORD_ALERT_WEBHOOK_URL=", "DISCORD_SLOW_API_WEBHOOK_URL=",
        "DISCORD_PROFILE_REPORT_WEBHOOK_URL=", "DISCORD_SLOW_API_ENABLED=false",
        "DISCORD_PROFILE_REPORT_ENABLED=false",
        "app.ai-extraction.jobs.worker-enabled=false", "app.push.worker-enabled=false",
        "apple.token-revocation.worker-enabled=false", "kakao.unlink.worker-enabled=false",
        "logging.level.org.hibernate.SQL=OFF", "logging.level.org.hibernate.orm.jdbc.bind=OFF"
})
class AccountLinkPersistenceTest {

    private static final String LINK_WEB = "/api/auth/account-link";
    private static final String LINK_MOBILE = "/api/auth/account-link/mobile";
    private static final String VERIFY = "/api/members/university-email/verify";
    private static final String STATUS = "/api/members/university-email/status";
    private static final String UNIVERSITY_EMAIL = "link@uos.ac.kr";
    private static final String APPLE_CLIENT = "com.giut.test";

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository users;
    @Autowired private UserProfileRepository profiles;
    @Autowired private AppleRefreshTokenRepository appleTokens;
    @Autowired private NotificationRepository notifications;
    @Autowired private BugReportRepository bugReports;
    @Autowired private KakaoAccountService kakaoAccounts;
    @Autowired private AppleAccountService appleAccounts;
    @Autowired private AppleTokenEncryptor encryptor;
    @Autowired private KakaoUnlinkWorker kakaoUnlinkWorker;
    @Autowired private AppleTokenRevocationWorker appleRevocationWorker;
    @Autowired private JwtProvider jwt;
    @Autowired private UniversityEmailSendRateLimiter sendRateLimiter;
    @Autowired private UniversityEmailHasher emailHasher;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManagerFactory entityManagerFactory;
    @MockitoBean private MailService mail;
    @MockitoBean private KakaoService kakao;
    @MockitoBean private AppleTokenClient apple;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @AfterEach
    void cleanUp() {
        // 모든 테스트가 한 이메일로 보내므로, 비우지 않으면 앞 테스트의 발송 횟수가 이어진다.
        ((Map<?, ?>) ReflectionTestUtils.getField(sendRateLimiter, "emails")).clear();
        notifications.deleteAll();
        bugReports.deleteAll();
        appleTokens.deleteAll();
        profiles.deleteAll();
        users.deleteAll();
    }

    @ParameterizedTest
    @EnumSource(OAuthProvider.class)
    void movesNewSocialLoginToExistingMemberInEitherOrder(OAuthProvider first) throws Exception {
        OAuthProvider second = other(first);
        User existing = verifiedMember(first, "first");
        LoginResponse added = login(second, "second");

        confirmEmail(added).andExpect(status().isConflict())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value(409))
                .andExpect(jsonPath("$.message").value(
                        first == OAuthProvider.KAKAO ? "이미 카카오로 가입한 계정이 있습니다." : "이미 Apple로 가입한 계정이 있습니다."))
                .andExpect(jsonPath("$.accountLink.provider").value(first.name()));
        String linked = mvc.perform(as(added, post(LINK_MOBILE))).andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.id").value(existing.getId()))
                .andExpect(jsonPath("$.email").value("first@example.com"))
                .andExpect(jsonPath("$.refreshToken").isString())
                .andReturn().getResponse().getContentAsString();

        assertThat(users.findAll()).singleElement().satisfies(member -> {
            assertThat(member.getId()).isEqualTo(existing.getId());
            assertThat(member.getEmail()).isEqualTo(existing.getEmail());
            assertThat(member.getNickname()).isEqualTo(existing.getNickname());
            assertThat(member.getUniversityEmailHash()).isEqualTo(emailHasher.hash(UNIVERSITY_EMAIL));
            assertThat(member.getOauthProvider()).isEqualTo(first);
            assertThat(member.getKakaoId()).isEqualTo(first == OAuthProvider.KAKAO ? "first" : "second");
            assertThat(member.getAppleId()).isEqualTo(first == OAuthProvider.APPLE ? "first" : "second");
        });
        assertThat(profiles.findById(existing.getId()).orElseThrow().getBio()).isEqualTo("보존할 소개");
        assertThat(appleTokens.findAll()).singleElement().satisfies(token -> {
            assertThat(token.getUser().getId()).isEqualTo(existing.getId());
            assertThat(encryptor.decrypt(token.getEncryptedToken()))
                    .isEqualTo(first == OAuthProvider.APPLE ? "token-first" : "token-second");
        });
        assertThat(notifications.findAll()).singleElement().satisfies(notification -> {
            assertThat(notification.getUser().getId()).isEqualTo(existing.getId());
            assertThat(notification.getNotificationType()).isEqualTo(Notification.Type.SYSTEM);
        });

        assertThat(jdbc.queryForList("select user_id from login_sessions", Long.class))
                .as("기존 계정의 로그인과 연결만 남고, 삭제한 계정의 로그인 기록은 함께 지워진다")
                .containsExactly(existing.getId(), existing.getId());

        assertThat(login(first, "first").getId()).isEqualTo(existing.getId());
        assertThat(login(second, "second").getId()).isEqualTo(existing.getId());
        assertThat(users.count()).isEqualTo(1);
        String linkedToken = JsonParser.parseString(linked).getAsJsonObject().get("accessToken").getAsString();
        mvc.perform(withToken(linkedToken, get(STATUS))).andExpect(status().isOk())
                .andExpect(jsonPath("$.universityVerified").value(true));
        mvc.perform(as(added, get(STATUS))).andExpect(status().isForbidden());
        mvc.perform(path(post("/api/auth/refresh")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + added.getRefreshToken() + "\"}"))
                .andExpect(status().isUnauthorized());
    }

    /** 배포하는 동안 이전 버전 서버가 원문으로 저장한 회원이다. */
    @ParameterizedTest
    @EnumSource(OAuthProvider.class)
    void memberStoredWithPlainEmailLogsInWithTheSameEmail(OAuthProvider provider) {
        User stored = users.saveAndFlush(User.createOAuthUser("first@example.com", "회원", provider, "first"));

        LoginResponse response = login(provider, "first");

        assertThat(response.getId()).isEqualTo(stored.getId());
        assertThat(response.getEmail()).isEqualTo("first@example.com");
    }

    /** 두 계정을 ID 순서로 잠그므로, 인증하지 않은 계정을 먼저 만들었으면 어느 쪽을 지울지 뒤바뀔 수 있다. */
    @ParameterizedTest
    @EnumSource(OAuthProvider.class)
    void deletesUnverifiedAccountEvenWhenItsIdIsSmaller(OAuthProvider verified) throws Exception {
        LoginResponse added = login(other(verified), "second");
        User existing = verifiedMember(verified, "first");
        assertThat(added.getId()).isLessThan(existing.getId());

        confirmEmail(added).andExpect(jsonPath("$.accountLink.provider").value(verified.name()));
        mvc.perform(as(added, post(LINK_MOBILE))).andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(existing.getId()));

        assertThat(login(verified, "first").getId()).isEqualTo(existing.getId());
        assertThat(login(other(verified), "second").getId()).isEqualTo(existing.getId());
        assertThat(users.findAll()).extracting(User::getId).containsExactly(existing.getId());
    }

    @ParameterizedTest
    @EnumSource(OAuthProvider.class)
    void withdrawalOfLinkedMemberDisconnectsBothProviders(OAuthProvider first) throws Exception {
        User existing = verifiedMember(first, "first");
        LoginResponse added = login(other(first), "second");
        confirmEmail(added).andExpect(jsonPath("$.accountLink").exists());
        mvc.perform(as(added, post(LINK_MOBILE))).andExpect(status().isOk());

        mvc.perform(withToken(jwt.generateAccessToken(users.findById(existing.getId()).orElseThrow()),
                delete("/api/users/me"))).andExpect(status().isNoContent());
        kakaoUnlinkWorker.unlinkWithdrawnMembers();
        appleRevocationWorker.revokeWithdrawnMembers();

        verify(kakao).unlink(first == OAuthProvider.KAKAO ? "first" : "second");
        verify(apple).revokeRefreshToken(first == OAuthProvider.APPLE ? "token-first" : "token-second", APPLE_CLIENT);
        assertThat(users.findById(existing.getId()).orElseThrow()).satisfies(withdrawn -> {
            assertThat(withdrawn.getKakaoUnlinkedAt()).isNotNull();
            assertThat(withdrawn.getKakaoId()).isNull();
            assertThat(withdrawn.getAppleId()).isNull();
        });
        assertThat(appleTokens.count()).isZero();
    }

    @ParameterizedTest(name = "{0}, 예약 작업 뒤 {1}")
    @CsvSource({"KAKAO, false", "KAKAO, true", "APPLE, false", "APPLE, true"})
    void withdrawnMemberJoinsAgainAsNewMemberAndKeepsTheNewConnection(OAuthProvider provider, boolean afterWorkers)
            throws Exception {
        User old = verifiedMember(OAuthProvider.KAKAO, "first");
        LoginResponse added = login(OAuthProvider.APPLE, "second");
        confirmEmail(added).andExpect(jsonPath("$.accountLink").exists());
        mvc.perform(as(added, post(LINK_MOBILE))).andExpect(status().isOk());
        appleTokens.saveAndFlush(AppleRefreshToken.create(old, "store.giut.test", encryptor.encrypt("token-web")));
        mvc.perform(withToken(jwt.generateAccessToken(users.findById(old.getId()).orElseThrow()),
                delete("/api/users/me"))).andExpect(status().isNoContent());
        if (afterWorkers) {
            runWorkers();
        }

        LoginResponse joined = login(provider, provider == OAuthProvider.KAKAO ? "first" : "second");
        confirmEmail(joined).andExpect(status().isOk());
        runWorkers();

        assertThat(users.count()).isEqualTo(2);
        assertThat(users.findById(old.getId()).orElseThrow()).satisfies(withdrawn -> {
            assertThat(withdrawn.getStatus()).isEqualTo(User.Status.DELETED);
            assertThat(withdrawn.getKakaoId()).isNull();
            assertThat(withdrawn.getAppleId()).isNull();
        });
        assertThat(users.findById(joined.getId()).orElseThrow()).satisfies(member -> {
            assertThat(member.getStatus()).isEqualTo(User.Status.ACTIVE);
            assertThat(member.getUniversityEmailHash()).isEqualTo(emailHasher.hash(UNIVERSITY_EMAIL));
            assertThat(member.getKakaoId()).isEqualTo(provider == OAuthProvider.KAKAO ? "first" : null);
            assertThat(member.getAppleId()).isEqualTo(provider == OAuthProvider.APPLE ? "second" : null);
        });
        if (provider == OAuthProvider.KAKAO) {
            verify(kakao, afterWorkers ? atLeastOnce() : never()).unlink(any());
            assertThat(appleTokens.count()).isZero();
        } else {
            verify(apple, afterWorkers ? atLeastOnce() : never()).revokeRefreshToken(any(), any());
            assertThat(appleTokens.findAll()).hasSize(afterWorkers ? 1 : 2)
                    .allSatisfy(token -> assertThat(token.getUser().getId()).isEqualTo(joined.getId()));
        }
    }

    /** 정보를 지우지 않던 때 탈퇴한 회원. 연결을 끊은 뒤 소셜 회원 ID까지 지우면 다시 찾을 수 없어 가입도 실패한다. */
    @ParameterizedTest(name = "{0}, 예약 작업 뒤 {1}")
    @CsvSource({"KAKAO, false", "KAKAO, true", "APPLE, false", "APPLE, true"})
    void memberWithdrawnBeforeErasureExistedIsErasedWhenJoiningAgain(OAuthProvider provider, boolean afterWorkers)
            throws Exception {
        User old = verifiedMember(provider, "first");
        changeStatus(old, User.Status.DELETED);
        if (afterWorkers) {
            runWorkers();
            User unlinked = users.findById(old.getId()).orElseThrow();
            assertThat(provider == OAuthProvider.KAKAO ? unlinked.getKakaoId() : unlinked.getAppleId()).isEqualTo("first");
            assertThat(provider == OAuthProvider.KAKAO ? unlinked.getKakaoUnlinkedAt() != null : appleTokens.count() == 0)
                    .as("연결을 끊었는지").isTrue();
        }

        LoginResponse joined = login(provider, "first");

        assertThat(joined.getId()).isNotEqualTo(old.getId());
        assertThat(users.findById(old.getId()).orElseThrow()).satisfies(erased -> {
            assertThat(erased.getEmail()).isEqualTo("withdrawn-" + old.getId());
            assertThat(erased).extracting("universityEmailHash", "oauthProviderId", "kakaoId", "appleId").containsOnlyNulls();
        });
        assertThat(profiles.findById(old.getId()).orElseThrow().getBio()).isNull();
        confirmEmail(joined).andExpect(status().isOk());
    }

    /** 이미 끊긴 연결은 예약 작업이 다시 보지 않으므로, 한쪽으로 가입할 때 다른 쪽 ID도 지워야 남지 않는다. */
    @ParameterizedTest(name = "{0}로 가입, 다른 쪽 연결 끊김 {1}")
    @CsvSource({"KAKAO, true", "KAKAO, false", "APPLE, true", "APPLE, false"})
    void joiningAgainErasesTheOtherSocialIdOnceItsConnectionIsCut(OAuthProvider provider, boolean otherCut) throws Exception {
        User old = verifiedMember(OAuthProvider.KAKAO, "first");
        LoginResponse added = login(OAuthProvider.APPLE, "second");
        confirmEmail(added).andExpect(jsonPath("$.accountLink").exists());
        mvc.perform(as(added, post(LINK_MOBILE))).andExpect(status().isOk());
        changeStatus(users.findById(old.getId()).orElseThrow(), User.Status.DELETED);
        if (provider == OAuthProvider.KAKAO || otherCut) {
            kakaoUnlinkWorker.unlinkWithdrawnMembers();
        }
        if (provider == OAuthProvider.APPLE || otherCut) {
            appleRevocationWorker.revokeWithdrawnMembers();
        }
        assertThat(users.findById(old.getId()).orElseThrow()).extracting("kakaoId", "appleId")
                .as("이 기능 전에 탈퇴한 회원은 연결을 끊어도 남는다").containsExactly("first", "second");

        login(provider, provider == OAuthProvider.KAKAO ? "first" : "second");

        assertThat(users.findById(old.getId()).orElseThrow()).extracting("kakaoId", "appleId").containsExactly(
                provider == OAuthProvider.APPLE && !otherCut ? "first" : null,
                provider == OAuthProvider.KAKAO && !otherCut ? "second" : null);
        runWorkers();
        assertThat(users.findById(old.getId()).orElseThrow()).extracting("kakaoId", "appleId").containsOnlyNulls();
        verify(kakao).unlink("first");
        verify(apple).revokeRefreshToken("token-second", APPLE_CLIENT);
    }

    @ParameterizedTest
    @EnumSource(OAuthProvider.class)
    void suspendedMemberCannotLogInOrJoinAgain(OAuthProvider provider) {
        changeStatus(verifiedMember(provider, "first"), User.Status.SUSPENDED);
        var before = accounts();

        assertThatThrownBy(() -> login(provider, "first")).isInstanceOf(AuthenticationFailedException.class);

        assertThat(accounts()).isEqualTo(before);
    }

    @Test
    void webLinkReplacesLoginCookiesAndNeedsOrigin() throws Exception {
        User existing = verifiedMember(OAuthProvider.KAKAO, "first");
        LoginResponse added = login(OAuthProvider.APPLE, "second");
        confirmEmail(added).andExpect(jsonPath("$.accountLink").exists());
        Cookie oldCookie = new Cookie("giut_access_token", added.getAccessToken());

        mvc.perform(path(post(LINK_WEB)).cookie(oldCookie)).andExpect(status().isUnauthorized());
        assertThat(users.existsById(added.getId())).isTrue();
        var response = mvc.perform(path(post(LINK_WEB)).cookie(oldCookie)
                        .header(HttpHeaders.ORIGIN, "http://localhost:3000"))
                .andExpect(status().isNoContent()).andReturn().getResponse();

        assertThat(response.getContentAsString()).isEmpty();
        assertThat(jwt.getUserIdAsLong(response.getCookie("giut_access_token").getValue())).isEqualTo(existing.getId());
        assertThat(jwt.readRefreshToken(response.getCookie("giut_refresh_token").getValue()).userId())
                .isEqualTo(existing.getId());
        assertThat(users.findAll()).extracting(User::getId).containsExactly(existing.getId());
    }

    /** 학교 인증 전에 보낸 리포트가 외래 키로 새 계정의 삭제를 막지 않고, 연결한 회원의 것으로 남아야 한다. */
    @Test
    void movesOnlyNewAccountsBugReportsToExistingMember() throws Exception {
        User existing = verifiedMember(OAuthProvider.KAKAO, "first");
        LoginResponse added = login(OAuthProvider.APPLE, "second");
        LoginResponse another = login(OAuthProvider.KAKAO, "third");
        mvc.perform(path(bugReport("로그인 안 함"))).andExpect(status().isUnauthorized());
        submitBugReport(jwt.generateAccessToken(existing), "기존 계정");
        submitBugReport(added.getAccessToken(), "새 계정 1");
        submitBugReport(added.getAccessToken(), "새 계정 2");
        submitBugReport(another.getAccessToken(), "다른 회원");

        confirmEmail(added).andExpect(jsonPath("$.accountLink.provider").value("KAKAO"));
        mvc.perform(as(added, post(LINK_MOBILE))).andExpect(status().isOk());

        assertThat(users.findAll()).extracting(User::getId)
                .containsExactlyInAnyOrder(existing.getId(), another.getId());
        assertThat(bugReports.findAll())
                .extracting(BugReport::getContent, report -> report.getReporter().getId())
                .containsExactlyInAnyOrder(tuple("기존 계정", existing.getId()), tuple("새 계정 1", existing.getId()),
                        tuple("새 계정 2", existing.getId()), tuple("다른 회원", another.getId()));
    }

    enum Unlinkable { NEW_ACCOUNT_HAS_RECORD, SAME_PROVIDER, EXISTING_SUSPENDED, EXISTING_DELETED }

    @ParameterizedTest
    @EnumSource(Unlinkable.class)
    void correctCodeDoesNotOfferLinkAndKeepsBothAccounts(Unlinkable reason) throws Exception {
        User existing = verifiedMember(OAuthProvider.KAKAO, "first");
        LoginResponse added = login(
                reason == Unlinkable.SAME_PROVIDER ? OAuthProvider.KAKAO : OAuthProvider.APPLE, "second");
        switch (reason) {
            case NEW_ACCOUNT_HAS_RECORD -> {
                // 인증했을 때 프로필을 만들고, 그 뒤 관리자가 인증을 해제한 회원
                User revoked = users.findById(added.getId()).orElseThrow();
                revoked.verifyUniversityEmail("revoked@uos.ac.kr");
                revoked = users.saveAndFlush(revoked);
                saveProfile(revoked);
                revoked = users.findById(added.getId()).orElseThrow();
                revoked.revokeUniversityVerification();
                users.saveAndFlush(revoked);
            }
            case EXISTING_SUSPENDED -> changeStatus(existing, User.Status.SUSPENDED);
            case EXISTING_DELETED -> changeStatus(existing, User.Status.DELETED);
            case SAME_PROVIDER -> { }
        }
        submitBugReport(added.getAccessToken(), "새 계정");
        var before = accounts();

        confirmEmail(added).andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("이미 인증에 사용된 학교 이메일입니다."))
                .andExpect(jsonPath("$.accountLink").doesNotExist());
        mvc.perform(as(added, post(LINK_MOBILE))).andExpect(status().isBadRequest());

        assertThat(accounts()).isEqualTo(before);
    }

    @ParameterizedTest
    @ValueSource(strings = {LINK_WEB, LINK_MOBILE})
    void linkWithoutConfirmedCodeIsBadRequestAndNeedsLogin(String link) throws Exception {
        verifiedMember(OAuthProvider.KAKAO, "first");
        LoginResponse added = login(OAuthProvider.APPLE, "second");
        String code = sendCode(added);
        mvc.perform(as(added, verification("000000".equals(code) ? "000001" : "000000"))).andExpect(status().isBadRequest());
        var before = accounts();

        mvc.perform(as(added, post(link))).andExpect(status().isBadRequest());
        mvc.perform(path(post(link))).andExpect(status().isUnauthorized());

        assertThat(accounts()).isEqualTo(before);
    }

    @Test
    void existingMemberSuspendedAfterConfirmationIsConflictAndKeepsBothAccounts() throws Exception {
        User existing = verifiedMember(OAuthProvider.KAKAO, "first");
        LoginResponse added = login(OAuthProvider.APPLE, "second");
        confirmEmail(added).andExpect(jsonPath("$.accountLink").exists());
        changeStatus(existing, User.Status.SUSPENDED);
        var before = accounts();

        mvc.perform(as(added, post(LINK_MOBILE))).andExpect(status().isConflict())
                .andExpect(jsonPath("$.accountLink").doesNotExist());

        assertThat(accounts()).isEqualTo(before);
    }

    /** 번호를 확인한 계정이 아니라 지금 그 이메일을 쓰는 계정에 연결하면, 확인한 적 없는 남의 계정에 로그인하게 된다. */
    @Test
    void emailTakenByAnotherMemberAfterConfirmationIsConflictAndKeepsAllAccounts() throws Exception {
        User existing = verifiedMember(OAuthProvider.KAKAO, "first");
        LoginResponse added = login(OAuthProvider.APPLE, "second");
        confirmEmail(added).andExpect(jsonPath("$.accountLink").exists());
        existing.revokeUniversityVerification();
        users.saveAndFlush(existing);
        LoginResponse newOwner = login(OAuthProvider.KAKAO, "third");
        confirmEmail(newOwner).andExpect(status().isOk());
        var before = accounts();

        mvc.perform(as(added, post(LINK_MOBILE))).andExpect(status().isConflict());

        assertThat(users.findAll()).extracting(User::getId)
                .containsExactlyInAnyOrder(existing.getId(), added.getId(), newOwner.getId());
        assertThat(accounts()).isEqualTo(before);
    }

    /** 엔티티를 지운 예전 테이블의 기록은 UserRecordRepository가 보지 못하고 외래 키만 삭제를 막는다. 이미 옮긴 리포트도 되돌려야 한다. */
    @Test
    void recordInTableWithoutEntityIsConflictAndKeepsBothAccounts() throws Exception {
        verifiedMember(OAuthProvider.KAKAO, "first");
        LoginResponse added = login(OAuthProvider.APPLE, "second");
        confirmEmail(added).andExpect(jsonPath("$.accountLink").exists());
        jdbc.execute("create table legacy_user_records (user_id bigint not null references users (id))");
        try {
            jdbc.update("insert into legacy_user_records values (?)", added.getId());
            submitBugReport(added.getAccessToken(), "새 계정");
            var before = accounts();

            mvc.perform(as(added, post(LINK_MOBILE))).andExpect(status().isConflict());

            assertThat(accounts()).isEqualTo(before);
        } finally {
            jdbc.execute("drop table legacy_user_records");
        }
    }

    /** 회원을 참조하는 엔티티를 추가하고 조회에 넣지 않으면, 기록이 있는 계정을 빈 계정으로 보고 삭제한다. */
    @Test
    void recordQueryCoversEveryEntityThatReferencesAMember() throws Exception {
        Set<String> movedDeletedOrAdminOnly = Set.of(AppleRefreshToken.class.getSimpleName(),
                BugReport.class.getSimpleName(), LoginSession.class.getSimpleName(),
                CompetitionVerificationLog.class.getSimpleName(), DuplicateReview.class.getSimpleName(),
                DuplicateAuditCandidate.class.getSimpleName());
        Set<String> referencingMember = entityManagerFactory.getMetamodel().getEntities().stream()
                .filter(AccountLinkPersistenceTest::referencesMember)
                .map(EntityType::getName)
                .filter(name -> !movedDeletedOrAdminOnly.contains(name))
                .collect(Collectors.toSet());
        String query = UserRecordRepository.class.getMethod("existsByUserId", Long.class)
                .getAnnotation(Query.class).value();
        Set<String> queried = Pattern.compile("select 1 from (\\w+) ").matcher(query).results()
                .map(match -> match.group(1)).collect(Collectors.toSet());

        assertThat(queried).as("UserRecordRepository.existsByUserId가 조회하는 엔티티")
                .containsExactlyInAnyOrderElementsOf(referencingMember);
    }

    private static boolean referencesMember(EntityType<?> entity) {
        return entity.getAttributes().stream().anyMatch(attribute -> attribute.getJavaType() == User.class
                || Set.of("userId", "senderId").contains(attribute.getName()));
    }

    /** 소셜 서버의 검증이 끝난 뒤의 실제 로그인 처리. */
    private LoginResponse login(OAuthProvider provider, String socialId) {
        String email = socialId + "@example.com";
        return switch (provider) {
            case KAKAO -> kakaoAccounts.login(new KakaoUserInfo(socialId, email, "회원-" + socialId));
            case APPLE -> appleAccounts.login(socialId, email, "회원-" + socialId, APPLE_CLIENT, "token-" + socialId);
        };
    }

    private void runWorkers() {
        kakaoUnlinkWorker.unlinkWithdrawnMembers();
        appleRevocationWorker.revokeWithdrawnMembers();
    }

    private User verifiedMember(OAuthProvider provider, String socialId) {
        User member = users.findById(login(provider, socialId).getId()).orElseThrow();
        member.verifyUniversityEmail(emailHasher.hash(UNIVERSITY_EMAIL));
        saveProfile(users.saveAndFlush(member));
        return users.findById(member.getId()).orElseThrow();
    }

    private void saveProfile(User member) {
        profiles.saveAndFlush(UserProfile.create(member, UserProfile.DepartmentType.COMPUTER_SCIENCE,
                UserProfile.ActivityStatus.RESTING, (short) 2, null, null, "보존할 소개", false, "[\"DEVELOPMENT\"]"));
    }

    private void changeStatus(User member, User.Status status) {
        ReflectionTestUtils.setField(member, "status", status);
        users.saveAndFlush(member);
    }

    private ResultActions confirmEmail(LoginResponse account) throws Exception {
        String code = sendCode(account);
        return mvc.perform(as(account, verification(code)));
    }

    private String sendCode(LoginResponse account) throws Exception {
        mvc.perform(as(account, post("/api/members/university-email/send")).contentType(MediaType.APPLICATION_JSON)
                .content("{\"universityEmail\":\"" + UNIVERSITY_EMAIL + "\"}")).andExpect(status().isOk());
        ArgumentCaptor<String> code = ArgumentCaptor.forClass(String.class);
        verify(mail, atLeastOnce()).sendUniversityVerificationCode(eq(UNIVERSITY_EMAIL), code.capture());
        return code.getValue();
    }

    private void submitBugReport(String token, String content) throws Exception {
        mvc.perform(withToken(token, bugReport(content))).andExpect(status().isCreated());
    }

    private static MockHttpServletRequestBuilder bugReport(String content) {
        return post("/api/bug-reports").contentType(MediaType.APPLICATION_JSON)
                .content("{\"content\":\"" + content + "\"}");
    }

    private static MockHttpServletRequestBuilder verification(String code) {
        return post(VERIFY).contentType(MediaType.APPLICATION_JSON)
                .content("{\"universityEmail\":\"" + UNIVERSITY_EMAIL + "\",\"code\":\"" + code + "\"}");
    }

    /** 두 계정과 딸린 행 전체. 연결이 거절되면 하나도 바뀌지 않아야 한다. */
    private List<List<Map<String, Object>>> accounts() {
        return List.of(jdbc.queryForList("select * from users order by id"),
                jdbc.queryForList("select * from apple_refresh_tokens order by id"),
                jdbc.queryForList("select user_id, bio from user_profiles order by user_id"),
                jdbc.queryForList("select * from notifications order by id"),
                jdbc.queryForList("select * from bug_reports order by id"));
    }

    private static OAuthProvider other(OAuthProvider provider) {
        return provider == OAuthProvider.KAKAO ? OAuthProvider.APPLE : OAuthProvider.KAKAO;
    }

    private static MockHttpServletRequestBuilder as(LoginResponse account, MockHttpServletRequestBuilder request) {
        return withToken(account.getAccessToken(), request);
    }

    private static MockHttpServletRequestBuilder withToken(String token, MockHttpServletRequestBuilder request) {
        return path(request).header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
    }

    private static MockHttpServletRequestBuilder path(MockHttpServletRequestBuilder request) {
        return request.with(servlet -> {
            servlet.setServletPath(servlet.getRequestURI());
            return servlet;
        });
    }
}
