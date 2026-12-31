package com.giut.server.auth.service;

import com.giut.server.auth.dto.response.LoginResponse;
import com.giut.server.auth.entity.AppleRefreshToken;
import com.giut.server.auth.repository.AppleRefreshTokenRepository;
import com.giut.server.auth.security.JwtProvider;
import com.giut.server.bugreport.repository.BugReportRepository;
import com.giut.server.notification.repository.NotificationRepository;
import com.giut.server.user.entity.User;
import com.giut.server.user.repository.UserBlockRepository;
import com.giut.server.user.repository.UserRepository;
import com.giut.server.user.service.UniversityEmailHasher;
import com.giut.server.user.service.UniversityEmailVerificationCodeStore;
import com.giut.server.user.service.UserWithdrawalService;
import com.giut.server.user.support.PersonalDataFixture;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;

import javax.sql.DataSource;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 한 기존 계정으로 연결하는 요청이 동시에 오거나 관리자의 인증 해제, 기존 회원의 차단, 새 계정의 버그 리포트와 겹칠 때를
 * MySQL의 실제 행 잠금으로 확인한다.
 * 직접 켤 때만 실행한다. 폐기용 스키마이므로 공유 DB를 가리키면 안 된다.
 */
@EnabledIfEnvironmentVariable(named = "GIUT_AUTH_MYSQL_TEST", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33399/giut_account_link_race_test?createDatabaseIfNotExist=true&useSSL=false&allowPublicKeyRetrieval=true",
        "spring.datasource.username=root", "spring.datasource.password=giut-local-test",
        "spring.datasource.driver-class-name=com.mysql.cj.jdbc.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.MySQLDialect",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.flyway.enabled=false",
        "jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "jwt.expiration-time=3600000", "jwt.refresh-expiration-time=1209600000",
        "apple.token-encryption-key=dGVzdC1vbmx5LWFwcGxlLXRva2VuLWtleS0zMi1ieXQ=",
        "DISCORD_ALERT_WEBHOOK_URL=", "DISCORD_SLOW_API_WEBHOOK_URL=",
        "DISCORD_PROFILE_REPORT_WEBHOOK_URL=", "DISCORD_SLOW_API_ENABLED=false",
        "DISCORD_PROFILE_REPORT_ENABLED=false",
        "app.ai-extraction.jobs.worker-enabled=false", "app.push.worker-enabled=false",
        "apple.token-revocation.worker-enabled=false", "kakao.unlink.worker-enabled=false"
})
class AccountLinkRaceMySqlTest {

    private static final String UNIVERSITY_EMAIL = "link@uos.ac.kr";

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository users;
    @Autowired private UserBlockRepository blocks;
    @Autowired private AppleRefreshTokenRepository appleTokens;
    @Autowired private NotificationRepository notifications;
    @Autowired private BugReportRepository bugReports;
    @Autowired private KakaoAccountService kakaoAccounts;
    @Autowired private AppleAccountService appleAccounts;
    @Autowired private UniversityEmailVerificationCodeStore codeStore;
    @Autowired private UniversityEmailHasher emailHasher;
    @Autowired private JwtProvider jwt;
    @Autowired private RaceGate gate;
    @Autowired private UserWithdrawalService withdrawals;
    @Autowired private EntityManager em;
    @Autowired private TransactionTemplate transactions;
    @Autowired private JdbcTemplate jdbc;

    private final ExecutorService executor = Executors.newFixedThreadPool(2);
    private MockMvc mvc;
    private Long existingId;
    private PersonalDataFixture personalData;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        personalData = new PersonalDataFixture(em, transactions, jdbc);
        existingId = kakaoAccounts.login(new KakaoUserInfo("kakao", "first@example.com", "기존 회원")).getId();
        User existing = users.findById(existingId).orElseThrow();
        existing.verifyUniversityEmail(emailHasher.hash(UNIVERSITY_EMAIL));
        users.saveAndFlush(existing);
        gate.watch(existingId);
    }

    @AfterEach
    void cleanUp() {
        executor.shutdownNow();
        personalData.deleteAll();
        notifications.deleteAll();
        bugReports.deleteAll();
        appleTokens.deleteAll();
        blocks.deleteAll();
        users.deleteAll();
    }

    @Test
    void sameLinkRequestTwiceAtOnceLinksOnce() throws Exception {
        LoginResponse added = confirmedAppleLogin("apple-1");

        List<MockHttpServletResponse> responses = linkConcurrently(added, added);

        assertThat(responses).extracting(MockHttpServletResponse::getStatus).containsExactlyInAnyOrder(200, 409);
        assertThat(gate.sawLockWait()).as("두 번째 요청이 잠금을 기다렸는지").isTrue();
        assertThat(users.findAll()).singleElement().satisfies(member -> {
            assertThat(member.getId()).isEqualTo(existingId);
            assertThat(member.getKakaoId()).isEqualTo("kakao");
            assertThat(member.getAppleId()).isEqualTo("apple-1");
        });
        assertThat(appleTokens.findAll()).singleElement()
                .satisfies(token -> assertThat(token.getUser().getId()).isEqualTo(existingId));
        assertThat(notifications.count()).isEqualTo(1);
    }

    @Test
    void twoAppleAccountsLinkingToOneMemberAtOnceLinksOneAndKeepsTheOther() throws Exception {
        LoginResponse first = confirmedAppleLogin("apple-1");
        LoginResponse second = confirmedAppleLogin("apple-2");

        List<MockHttpServletResponse> responses = linkConcurrently(first, second);

        assertThat(responses).extracting(MockHttpServletResponse::getStatus).containsExactlyInAnyOrder(200, 409);
        assertThat(gate.sawLockWait()).as("두 번째 요청이 잠금을 기다렸는지").isTrue();
        boolean firstWon = responses.getFirst().getStatus() == 200;
        LoginResponse loser = firstWon ? second : first;
        assertThat(users.findById(existingId).orElseThrow().getAppleId()).isEqualTo(firstWon ? "apple-1" : "apple-2");
        assertThat(users.findAll()).extracting(User::getId).containsExactlyInAnyOrder(existingId, loser.getId());
        assertThat(users.findById(loser.getId()).orElseThrow().getAppleId()).isEqualTo(firstWon ? "apple-2" : "apple-1");
        assertThat(appleTokens.findAll()).extracting(token -> token.getUser().getId())
                .containsExactlyInAnyOrder(existingId, loser.getId());
        assertThat(notifications.count()).isEqualTo(1);
    }

    /** 두 요청이 잠그는 순서가 어긋나면 서로 기다리다 교착으로 한쪽이 500이 된다. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void linkAndRevocationOfExistingMemberAtOnceFinishInOrder(boolean linkFirst) throws Exception {
        LoginResponse added = confirmedAppleLogin("apple-1");
        User admin = users.saveAndFlush(User.createAdmin("admin@example.com", "unused", "관리자"));

        CompletableFuture<MockHttpServletResponse> first =
                CompletableFuture.supplyAsync(() -> linkFirst ? link(added) : revoke(admin, existingId), executor);
        gate.awaitFirstRead();
        CompletableFuture<MockHttpServletResponse> second =
                CompletableFuture.supplyAsync(() -> linkFirst ? revoke(admin, existingId) : link(added), executor);
        int firstStatus = first.get(30, TimeUnit.SECONDS).getStatus();
        int secondStatus = second.get(30, TimeUnit.SECONDS).getStatus();

        assertThat(List.of(firstStatus, secondStatus))
                .isEqualTo(linkFirst ? List.of(200, 204) : List.of(204, 409));
        assertThat(gate.sawLockWait()).as("두 번째 요청이 잠금을 기다렸는지").isTrue();
        User existing = users.findById(existingId).orElseThrow();
        assertThat(existing.getUniversityEmailHash()).isNull();
        assertThat(existing.getUniversityVerifiedAt()).isNull();
        assertThat(existing.getAppleId()).isEqualTo(linkFirst ? "apple-1" : null);
        assertThat(users.existsById(added.getId())).isEqualTo(!linkFirst);
        assertThat(appleTokens.findAll()).singleElement().satisfies(token ->
                assertThat(token.getUser().getId()).isEqualTo(linkFirst ? existingId : added.getId()));
    }

    /** 새 계정은 해제해도 회원 정보가 그대로라, 연결이 잠근 뒤 승인을 다시 읽어야만 해제된 것을 안다. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void linkAndRevocationOfNewAccountAtOnceFinishInOrder(boolean linkFirst) throws Exception {
        LoginResponse added = confirmedAppleLogin("apple-1");
        User admin = users.saveAndFlush(User.createAdmin("admin@example.com", "unused", "관리자"));
        gate.watch(added.getId());

        CompletableFuture<MockHttpServletResponse> first = CompletableFuture.supplyAsync(
                () -> linkFirst ? link(added) : revoke(admin, added.getId()), executor);
        gate.awaitFirstRead();
        CompletableFuture<MockHttpServletResponse> second = CompletableFuture.supplyAsync(
                () -> linkFirst ? revoke(admin, added.getId()) : link(added), executor);
        int firstStatus = first.get(30, TimeUnit.SECONDS).getStatus();
        int secondStatus = second.get(30, TimeUnit.SECONDS).getStatus();

        assertThat(List.of(firstStatus, secondStatus))
                .isEqualTo(linkFirst ? List.of(200, 404) : List.of(204, 400));
        assertThat(gate.sawLockWait()).as("두 번째 요청이 잠금을 기다렸는지").isTrue();
        User existing = users.findById(existingId).orElseThrow();
        assertThat(existing.getUniversityEmailHash()).isEqualTo(emailHasher.hash(UNIVERSITY_EMAIL));
        assertThat(existing.getUniversityVerifiedAt()).isNotNull();
        assertThat(existing.getKakaoId()).isEqualTo("kakao");
        assertThat(existing.getAppleId()).isEqualTo(linkFirst ? "apple-1" : null);
        assertThat(users.findById(added.getId()).map(User::getAppleId))
                .isEqualTo(linkFirst ? Optional.empty() : Optional.of("apple-1"));
        assertThat(appleTokens.findAll()).singleElement().satisfies(token ->
                assertThat(token.getUser().getId()).isEqualTo(linkFirst ? existingId : added.getId()));
        assertThat(notifications.count()).isEqualTo(linkFirst ? 1 : 0);
    }

    /** 차단은 ID가 작은 회원부터 잠근다. 연결이 새 계정부터 잠그면 서로 기다리다 교착된다. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void linkAndBlockOfNewAccountAtOnceFinishInOrder(boolean linkFirst) throws Exception {
        LoginResponse added = confirmedAppleLogin("apple-1");

        CompletableFuture<MockHttpServletResponse> first =
                CompletableFuture.supplyAsync(() -> linkFirst ? link(added) : block(added), executor);
        gate.awaitFirstRead();
        CompletableFuture<MockHttpServletResponse> second =
                CompletableFuture.supplyAsync(() -> linkFirst ? block(added) : link(added), executor);
        int firstStatus = first.get(30, TimeUnit.SECONDS).getStatus();
        int secondStatus = second.get(30, TimeUnit.SECONDS).getStatus();

        assertThat(List.of(firstStatus, secondStatus))
                .isEqualTo(linkFirst ? List.of(200, 404) : List.of(200, 409));
        assertThat(gate.sawLockWait()).as("두 번째 요청이 잠금을 기다렸는지").isTrue();
        assertThat(users.findById(existingId).orElseThrow().getAppleId()).isEqualTo(linkFirst ? "apple-1" : null);
        assertThat(users.findById(added.getId()).map(User::getAppleId))
                .isEqualTo(linkFirst ? Optional.empty() : Optional.of("apple-1"));
        assertThat(blocks.count()).isEqualTo(linkFirst ? 0 : 1);
        assertThat(appleTokens.findAll()).singleElement().satisfies(token ->
                assertThat(token.getUser().getId()).isEqualTo(linkFirst ? existingId : added.getId()));
        assertThat(notifications.count()).isEqualTo(linkFirst ? 1 : 0);
    }

    /** 접수가 새 계정을 잠그지 않으면, 리포트를 옮긴 뒤 저장된 리포트가 외래 키로 삭제를 막거나 삭제된 회원에게 저장하다 실패한다. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void linkAndBugReportOfNewAccountAtOnceFinishInOrder(boolean linkFirst) throws Exception {
        LoginResponse added = confirmedAppleLogin("apple-1");
        gate.watch(added.getId());

        CompletableFuture<MockHttpServletResponse> first =
                CompletableFuture.supplyAsync(() -> linkFirst ? link(added) : submitBugReport(added), executor);
        gate.awaitFirstRead();
        CompletableFuture<MockHttpServletResponse> second =
                CompletableFuture.supplyAsync(() -> linkFirst ? submitBugReport(added) : link(added), executor);
        int firstStatus = first.get(30, TimeUnit.SECONDS).getStatus();
        int secondStatus = second.get(30, TimeUnit.SECONDS).getStatus();

        assertThat(List.of(firstStatus, secondStatus))
                .isEqualTo(linkFirst ? List.of(200, 403) : List.of(201, 200));
        assertThat(gate.sawLockWait()).as("두 번째 요청이 잠금을 기다렸는지").isTrue();
        assertThat(users.findAll()).extracting(User::getId).containsExactly(existingId);
        assertThat(bugReports.findAll()).extracting(report -> report.getReporter().getId())
                .isEqualTo(linkFirst ? List.of() : List.of(existingId));
    }

    /** 지우는 쿼리의 외래 키 순서, JSON 컬럼, 소셜 회원 ID를 비우는 case 식을 실제 MySQL에서 확인한다. */
    @ParameterizedTest(name = "정보를 지우지 않던 때 탈퇴 {0}")
    @ValueSource(booleans = {false, true})
    void withdrawalErasesPersonalDataAndSameSocialAccountsJoinAgain(boolean withdrawnBeforeErasure) {
        gate.watch(0L); // 동시에 보내는 요청이 없으므로 기다리지 않게 한다.
        LoginResponse added = confirmedAppleLogin("apple-1");
        assertThat(link(added).getStatus()).isEqualTo(200);
        Long otherId = kakaoAccounts.login(new KakaoUserInfo("other", "other@example.com", "다른 회원")).getId();
        personalData.save(existingId, otherId);
        personalData.save(otherId, existingId);
        var otherData = personalData.ownedRows(otherId);
        var otherRows = personalData.memberRows(otherId);

        if (withdrawnBeforeErasure) {
            jdbc.update("update users set status = 'DELETED' where id = ?", existingId);
        } else {
            withdrawals.withdraw(existingId);
            assertErased(existingId);
        }
        // 예약 작업이 카카오와 Apple의 연결을 끊은 뒤 부르는 쿼리
        AppleRefreshToken token = appleTokens.findAll().getFirst();
        appleTokens.clearAppleIdIfAllRevoked(existingId);
        assertThat(users.findById(existingId).orElseThrow().getAppleId()).as("토큰이 남아 있음").isEqualTo("apple-1");
        users.markKakaoUnlinked(existingId, LocalDateTime.now());
        appleTokens.deleteRevoked(token.getId(), token.getEncryptedToken());
        appleTokens.clearAppleIdIfAllRevoked(existingId);
        User unlinked = users.findById(existingId).orElseThrow();
        assertThat(unlinked.getKakaoUnlinkedAt()).isNotNull();
        assertThat(unlinked.getKakaoId()).isEqualTo(withdrawnBeforeErasure ? "kakao" : null);
        assertThat(unlinked.getAppleId()).isEqualTo(withdrawnBeforeErasure ? "apple-1" : null);

        Long kakaoJoined = kakaoAccounts.login(new KakaoUserInfo("kakao", "first@example.com", "새 회원")).getId();
        Long appleJoined = appleAccounts.login(
                "apple-1", "first@example.com", "새 회원", "com.giut.test", "token-new").getId();

        assertThat(users.findAll()).extracting(User::getId)
                .containsExactlyInAnyOrder(existingId, otherId, kakaoJoined, appleJoined);
        assertErased(existingId);
        assertThat(users.findById(existingId).orElseThrow()).extracting("kakaoId", "appleId").containsOnlyNulls();
        assertThat(personalData.ownedRows(otherId)).isEqualTo(otherData);
        assertThat(personalData.memberRows(otherId)).isEqualTo(otherRows);
    }

    /** 하위 쿼리가 있는 삭제는 다른 회원의 행까지 잠글 수 있어, 서로 다른 회원의 탈퇴끼리도 교착이 날 수 있다. */
    @Test
    void differentMembersWithdrawingAtOnceBothSucceed() throws Exception {
        List<User> members = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            Long id = kakaoAccounts.login(new KakaoUserInfo("w" + i, "w" + i + "@example.com", "회원")).getId();
            personalData.save(id, existingId);
            members.add(users.findById(id).orElseThrow());
        }
        personalData.saveOtherMembersPortfolios();
        CyclicBarrier start = new CyclicBarrier(2);

        List<Integer> statuses = new ArrayList<>();
        for (int i = 0; i < members.size(); i += 2) {
            User one = members.get(i);
            User other = members.get(i + 1);
            CompletableFuture<Integer> first = CompletableFuture.supplyAsync(() -> withdraw(one, start), executor);
            CompletableFuture<Integer> second = CompletableFuture.supplyAsync(() -> withdraw(other, start), executor);
            statuses.add(first.get(30, TimeUnit.SECONDS));
            statuses.add(second.get(30, TimeUnit.SECONDS));
        }

        assertThat(statuses).hasSize(20).containsOnly(204);
        assertThat(members).allSatisfy(member -> assertErased(member.getId()));
    }

    private int withdraw(User member, CyclicBarrier start) {
        try {
            start.await(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException("두 탈퇴 요청이 만나지 못했다", e);
        }
        return perform(delete("/api/users/me").servletPath("/api/users/me"), jwt.generateAccessToken(member)).getStatus();
    }

    private void assertErased(Long userId) {
        assertThat(personalData.ownedRows(userId)).allSatisfy((table, rows) -> assertThat(rows).as(table).isEmpty());
        assertThat(users.findById(userId).orElseThrow())
                .extracting("studentNo", "universityEmailHash", "universityVerifiedAt", "oauthProviderId").containsOnlyNulls();
        assertThat(jdbc.queryForObject("select concat(json_type(primary_roles), json_length(primary_roles)) "
                + "from user_profiles where user_id = ? and bio is null", String.class, userId)).isEqualTo("ARRAY0");
        assertThat(personalData.reportOf(userId)).containsEntry("snapshot_nickname", "탈퇴한 회원")
                .containsEntry("snapshot_bio", null).containsEntry("description", "신고 설명");
    }

    private LoginResponse confirmedAppleLogin(String appleId) {
        LoginResponse account = appleAccounts.login(
                appleId, appleId + "@example.com", "새 회원", "com.giut.test", "token-" + appleId);
        codeStore.allowLink(account.getId(), existingId, emailHasher.hash(UNIVERSITY_EMAIL));
        return account;
    }

    private List<MockHttpServletResponse> linkConcurrently(LoginResponse first, LoginResponse second) throws Exception {
        CompletableFuture<MockHttpServletResponse> one = CompletableFuture.supplyAsync(() -> link(first), executor);
        CompletableFuture<MockHttpServletResponse> two = CompletableFuture.supplyAsync(() -> link(second), executor);
        return List.of(one.get(30, TimeUnit.SECONDS), two.get(30, TimeUnit.SECONDS));
    }

    private MockHttpServletResponse link(LoginResponse account) {
        String path = "/api/auth/account-link/mobile";
        return perform(post(path).servletPath(path), account.getAccessToken());
    }

    private MockHttpServletResponse revoke(User admin, Long userId) {
        String path = "/api/admin/users/" + userId + "/university-verification";
        return perform(delete(path).servletPath(path), jwt.generateAccessToken(admin));
    }

    private MockHttpServletResponse block(LoginResponse target) {
        String path = "/api/users/" + target.getId() + "/block";
        return perform(post(path).servletPath(path), jwt.generateAccessToken(users.findById(existingId).orElseThrow()));
    }

    private MockHttpServletResponse submitBugReport(LoginResponse account) {
        String path = "/api/bug-reports";
        return perform(post(path).servletPath(path).contentType(MediaType.APPLICATION_JSON)
                .content("{\"content\":\"인증 메일이 안 와요\"}"), account.getAccessToken());
    }

    private MockHttpServletResponse perform(MockHttpServletRequestBuilder request, String accessToken) {
        try {
            return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                    .andReturn().getResponse();
        } catch (Exception e) {
            throw new IllegalStateException("요청 실패", e);
        }
    }

    /**
     * 지켜보는 계정(처음에는 기존 계정)을 잠그고 먼저 읽은 요청을 세워 둔다. 다른 요청이 잠금을 기다리는 것이 보이면 다시 보낸다.
     * 잠금이 없으면 다른 요청도 그 계정을 읽으므로, 그때도 보내서 둘 다 조건을 확인하게 한다.
     */
    static class RaceGate {
        private final DataSource dataSource;
        private final AtomicInteger watchedReads = new AtomicInteger();
        private volatile Long watchedId;
        private volatile CountDownLatch firstRead = new CountDownLatch(1);
        private volatile boolean sawLockWait;

        RaceGate(DataSource dataSource) {
            this.dataSource = dataSource;
        }

        void watch(Long watchedId) {
            watchedReads.set(0);
            sawLockWait = false;
            firstRead = new CountDownLatch(1);
            this.watchedId = watchedId;
        }

        void awaitFirstRead() throws InterruptedException {
            assertThat(firstRead.await(10, TimeUnit.SECONDS)).as("첫 요청이 지켜보는 계정을 읽었는지").isTrue();
        }

        boolean sawLockWait() {
            return sawLockWait;
        }

        void onUserLocked(Object userId) throws Exception {
            if (!userId.equals(watchedId) || watchedReads.incrementAndGet() > 1) {
                return;
            }
            firstRead.countDown();
            long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            while (System.nanoTime() < deadline) {
                sawLockWait = isWaitingForUserLock();
                if (sawLockWait || watchedReads.get() > 1) {
                    return;
                }
                Thread.sleep(25);
            }
            throw new IllegalStateException("다른 요청이 잠금에도 계정 조회에도 도착하지 않았다");
        }

        private boolean isWaitingForUserLock() throws SQLException {
            try (Connection connection = dataSource.getConnection();
                 Statement statement = connection.createStatement();
                 ResultSet rows = statement.executeQuery("""
                         SELECT COUNT(*) FROM performance_schema.data_locks
                         WHERE object_schema = DATABASE() AND object_name = 'users' AND lock_status = 'WAITING'
                         """)) {
                rows.next();
                return rows.getInt(1) > 0;
            }
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class RaceConfiguration {
        @Bean
        RaceGate raceGate(DataSource dataSource) {
            return new RaceGate(dataSource);
        }

        /** Spring Data 저장소는 Mockito spy로 실제 메서드를 부를 수 없어, 실제 빈을 감싸는 프록시로 끼운다. */
        @Bean
        static BeanPostProcessor gatedUserRepository(ObjectProvider<RaceGate> gate) {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String beanName) {
                    if (!(bean instanceof UserRepository)) {
                        return bean;
                    }
                    return Proxy.newProxyInstance(UserRepository.class.getClassLoader(),
                            new Class<?>[]{UserRepository.class}, (proxy, method, args) -> {
                                try {
                                    Object result = method.invoke(bean, args);
                                    if (method.getName().equals("findByIdForUpdate")) {
                                        gate.getObject().onUserLocked(args[0]);
                                    }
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
