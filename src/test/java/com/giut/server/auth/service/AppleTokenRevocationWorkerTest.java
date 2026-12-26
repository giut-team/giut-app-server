package com.giut.server.auth.service;

import com.giut.server.auth.entity.AppleRefreshToken;
import com.giut.server.auth.repository.AppleRefreshTokenRepository;
import com.giut.server.auth.security.JwtProvider;
import com.giut.server.user.entity.User;
import com.giut.server.user.repository.UserRepository;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.client.reactive.MockClientHttpRequest;
import org.springframework.scheduling.config.FixedDelayTask;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.ExchangeStrategies;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.util.UriComponentsBuilder;
import reactor.core.publisher.Mono;

import javax.sql.DataSource;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 탈퇴한 회원의 Apple 토큰 폐기. 가짜 Apple 응답을 쓰고, 1분을 기다리지 않도록 예약 메서드를 직접 부른다. */
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:giut_apple_revocation;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.flyway.enabled=false",
        "spring.jpa.show-sql=false", "jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "jwt.expiration-time=3600000", "jwt.refresh-expiration-time=1209600000",
        "apple.token-encryption-key=" + AppleTokenRevocationWorkerTest.ENCRYPTION_KEY,
        "DISCORD_ALERT_WEBHOOK_URL=", "DISCORD_SLOW_API_WEBHOOK_URL=",
        "DISCORD_PROFILE_REPORT_WEBHOOK_URL=", "DISCORD_SLOW_API_ENABLED=false",
        "DISCORD_PROFILE_REPORT_ENABLED=false",
        // 2초마다 DB를 읽는 작업자가 측정 순간 커넥션을 잡으면 active 커넥션 수가 흔들린다.
        "app.ai-extraction.jobs.worker-enabled=false", "app.push.worker-enabled=false",
        "logging.level.org.hibernate.SQL=OFF", "logging.level.org.hibernate.orm.jdbc.bind=OFF"
})
class AppleTokenRevocationWorkerTest {

    static final String ENCRYPTION_KEY = "dGVzdC1vbmx5LWFwcGxlLXRva2VuLWtleS0zMi1ieXQ=";
    private static final String WEB = "store.giut.test";
    private static final String APP = "com.giut.test";
    private static final String MISCONFIGURED = "misconfigured.test";

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository users;
    @Autowired private AppleRefreshTokenRepository tokens;
    @Autowired private AppleTokenEncryptor encryptor;
    @Autowired private AppleTokenClient appleClient;
    @Autowired private AppleAccountService appleAccounts;
    @Autowired private AppleTokenRevocationWorker worker;
    @Autowired private JwtProvider jwt;
    @Autowired private DataSource dataSource;
    @Autowired private List<ScheduledTaskHolder> scheduledTasks;
    @MockitoBean private ExchangeFunction exchange;
    @MockitoBean private AppleClientSecretProvider clientSecrets;

    private final List<Revocation> revocations = new CopyOnWriteArrayList<>();
    private volatile Function<Revocation, HttpStatus> apple = revocation -> HttpStatus.OK;

    /** Apple이 받은 폐기 요청. */
    private record Revocation(String token, String clientId) {
    }

    @BeforeEach
    void setUp() {
        when(clientSecrets.createClientSecret(anyString())).thenReturn("test-client-secret");
        when(clientSecrets.createClientSecret(MISCONFIGURED)).thenThrow(new IllegalStateException("Apple 키 설정 없음"));
        when(exchange.exchange(any())).thenAnswer(invocation -> {
            Revocation revocation = read(invocation.getArgument(0));
            revocations.add(revocation);
            return Mono.just(ClientResponse.create(apple.apply(revocation)).build());
        });
    }

    @AfterEach
    void cleanUp() {
        tokens.deleteAll();
        users.deleteAll();
    }

    @Test
    void revokesEveryTokenOfWithdrawnMemberAfterWithdrawalAndLeavesOtherMembersAlone() throws Exception {
        User member = member("member", User.Status.ACTIVE);
        save(member, WEB, "web-token");
        save(member, APP, "app-token");
        Long active = save(member("active", User.Status.ACTIVE), WEB, "active-token");
        Long suspended = save(member("suspended", User.Status.SUSPENDED), WEB, "suspended-token");

        MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build()
                .perform(delete("/api/users/me").servletPath("/api/users/me")
                        .header("Authorization", "Bearer " + jwt.generateAccessToken(member)))
                .andExpect(status().isNoContent());
        assertThat(revocations).as("탈퇴 API는 Apple을 부르지 않는다").isEmpty();

        worker.revokeWithdrawnMembers();

        assertThat(revocations).containsExactlyInAnyOrder(
                new Revocation("web-token", WEB), new Revocation("app-token", APP));
        assertThat(remainingIds()).containsExactlyInAnyOrder(active, suspended);
    }

    @Test
    void appleIdIsErasedOnlyAfterEveryTokenIsRevoked() throws Exception {
        User member = member("member", User.Status.ACTIVE);
        save(member, WEB, "web-token");
        Long failing = save(member, APP, "app-token");
        User withoutToken = member("without-token", User.Status.ACTIVE);
        for (User withdrawing : List.of(member, withoutToken)) {
            MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build()
                    .perform(delete("/api/users/me").servletPath("/api/users/me")
                            .header("Authorization", "Bearer " + jwt.generateAccessToken(withdrawing)))
                    .andExpect(status().isNoContent());
        }
        assertThat(users.findById(withoutToken.getId()).orElseThrow().getAppleId()).isNull();
        apple = revocation -> revocation.token().equals("app-token")
                ? HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.OK;

        worker.revokeWithdrawnMembers();

        assertThat(remainingIds()).containsExactly(failing);
        assertThat(users.findById(member.getId()).orElseThrow().getAppleId()).isEqualTo("apple-member");

        apple = revocation -> HttpStatus.OK;
        worker.revokeWithdrawnMembers();

        assertThat(tokens.count()).isZero();
        assertThat(users.findById(member.getId()).orElseThrow().getAppleId()).isNull();
    }

    @Test
    void failedTokensDoNotBlockLaterOnesAndAreRetriedNextRun(CapturedOutput output) {
        Long rejected = save(member("rejected", User.Status.DELETED), WEB, "rejected-token");
        Long misconfigured = save(member("misconfigured", User.Status.DELETED), MISCONFIGURED, "misconfigured-token");
        Long notBase64 = saveRaw(member("not-base64", User.Status.DELETED), "not base64!");
        Long tooShort = saveRaw(member("too-short", User.Status.DELETED), "AAAA");
        save(member("last", User.Status.DELETED), WEB, "last-token");
        apple = revocation -> revocation.token().equals("rejected-token")
                ? HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.OK;

        worker.revokeWithdrawnMembers();

        assertThat(revocations).extracting(Revocation::token).containsExactly("rejected-token", "last-token");
        assertThat(remainingIds()).containsExactlyInAnyOrder(rejected, misconfigured, notBase64, tooShort);

        apple = revocation -> HttpStatus.OK;
        worker.revokeWithdrawnMembers();

        assertThat(remainingIds()).containsExactlyInAnyOrder(misconfigured, notBase64, tooShort);
        assertThat(output.getAll()).contains("tokenId=" + rejected)
                .doesNotContain("rejected-token", "misconfigured-token", "last-token", ENCRYPTION_KEY);
    }

    @Test
    void tokenReplacedWhileRevokingIsKeptAndRevokedNextRun() {
        Long id = save(member("member", User.Status.DELETED), WEB, "old-token");
        apple = revocation -> {
            if (revocation.token().equals("old-token")) {
                AppleRefreshToken saved = tokens.findById(id).orElseThrow();
                saved.replace(encryptor.encrypt("new-token"));
                tokens.saveAndFlush(saved);
            }
            return HttpStatus.OK;
        };

        worker.revokeWithdrawnMembers();
        assertThat(tokens.findById(id)).get()
                .satisfies(saved -> assertThat(encryptor.decrypt(saved.getEncryptedToken())).isEqualTo("new-token"));

        worker.revokeWithdrawnMembers();
        assertThat(revocations).extracting(Revocation::token).containsExactly("old-token", "new-token");
        assertThat(tokens.count()).isZero();
    }

    @Test
    void tokenOfMemberWhoRejoinsWhileEarlierMemberIsRevokedIsKept() {
        User first = member("first", User.Status.DELETED);
        User second = member("second", User.Status.DELETED);
        List.of(first, second).forEach(User::erasePersonalInfo);
        users.saveAllAndFlush(List.of(first, second));
        save(first, WEB, "first-token");
        Long kept = save(second, WEB, "second-token");
        apple = revocation -> {
            if (revocation.token().equals("first-token")) {
                // Apple이 새 토큰을 주지 않은 로그인이라 예전 토큰이 그대로 새 회원에게 옮겨진다.
                appleAccounts.login("apple-second", "rejoined@example.com", "재가입", WEB, null);
            }
            return HttpStatus.OK;
        };

        worker.revokeWithdrawnMembers();

        assertThat(revocations).containsExactly(new Revocation("first-token", WEB));
        assertThat(remainingIds()).containsExactly(kept);
        assertThat(users.findById(first.getId()).orElseThrow().getAppleId()).isNull();
        User rejoined = users.findByAppleId("apple-second").orElseThrow();
        assertThat(rejoined.getId()).isNotEqualTo(second.getId());
        assertThat(rejoined.getStatus()).isEqualTo(User.Status.ACTIVE);
        assertThat(tokens.findByUser_IdAndClientId(rejoined.getId(), WEB)).get()
                .satisfies(token -> assertThat(token.getId()).isEqualTo(kept));
    }

    @Test
    void scheduledRunWaitsForAppleOnItsOwnThreadWithoutConnectionAndDoesNotOverlap() throws Exception {
        save(member("member", User.Status.DELETED), WEB, "slow-token");
        var pool = dataSource.unwrap(HikariDataSource.class).getHikariPoolMXBean();
        var appleCalled = new CountDownLatch(1);
        var appleAnswers = new CountDownLatch(1);
        List<String> threads = new CopyOnWriteArrayList<>();
        AtomicInteger connections = new AtomicInteger(-1);
        apple = revocation -> {
            threads.add(Thread.currentThread().getName());
            connections.set(pool.getActiveConnections());
            appleCalled.countDown();
            awaitQuietly(appleAnswers);
            return HttpStatus.OK;
        };
        AtomicInteger lookups = new AtomicInteger();
        AppleRefreshTokenRepository repository = mock(AppleRefreshTokenRepository.class, invocation -> {
            if (invocation.getMethod().getName().equals("findByUser_StatusOrderById")) {
                lookups.incrementAndGet();
            }
            return invocation.getMethod().invoke(tokens, invocation.getArguments());
        });
        var enabledWorker = new AppleTokenRevocationWorker(repository, encryptor, appleClient, true);
        try {
            enabledWorker.scheduledRevocation();
            assertThat(appleCalled.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(appleAnswers.getCount()).as("예약 메서드는 Apple 응답 전에 끝난다").isEqualTo(1);
            enabledWorker.scheduledRevocation();
            appleAnswers.countDown();

            await().atMost(Duration.ofSeconds(5)).until(() -> tokens.count() == 0);
            assertThat(threads).containsExactly("apple-token-revocation");
            assertThat(connections).as("Apple 응답을 기다리는 동안 active 커넥션").hasValue(0);
            // 겹친 예약이 뒤에 쌓였다면 앞 실행이 끝난 뒤 한 번 더 조회한다.
            await().during(Duration.ofMillis(300)).atMost(Duration.ofSeconds(2)).until(() -> lookups.get() == 1);
        } finally {
            appleAnswers.countDown();
            enabledWorker.shutdown();
        }
    }

    @Test
    void failedLookupDoesNotStopTheNextScheduledRun() {
        AtomicInteger lookups = new AtomicInteger();
        AppleRefreshTokenRepository repository = mock(AppleRefreshTokenRepository.class);
        when(repository.findByUser_StatusOrderById(User.Status.DELETED)).thenAnswer(invocation -> {
            if (lookups.incrementAndGet() == 1) {
                throw new QueryTimeoutException("DB 응답 없음");
            }
            return List.of();
        });
        var enabledWorker = new AppleTokenRevocationWorker(repository, encryptor, appleClient, true);
        try {
            await().atMost(Duration.ofSeconds(5)).until(() -> {
                enabledWorker.scheduledRevocation();
                return lookups.get() >= 2;
            });
        } finally {
            enabledWorker.shutdown();
        }
    }

    @Test
    void isScheduledEveryMinute() {
        assertThat(scheduledTasks).flatExtracting(ScheduledTaskHolder::getScheduledTasks)
                .filteredOn(task -> task.toString().endsWith("AppleTokenRevocationWorker.scheduledRevocation"))
                .singleElement().satisfies(task -> assertThat(task.getTask()).isInstanceOfSatisfying(FixedDelayTask.class,
                        fixedDelay -> assertThat(fixedDelay.getIntervalDuration()).isEqualTo(Duration.ofMinutes(1))));
    }

    private User member(String name, User.Status status) {
        User user = User.createOAuthUser(name + "@example.com", name, User.OAuthProvider.APPLE, "apple-" + name);
        ReflectionTestUtils.setField(user, "status", status);
        return users.saveAndFlush(user);
    }

    private Long save(User user, String clientId, String token) {
        return tokens.saveAndFlush(AppleRefreshToken.create(user, clientId, encryptor.encrypt(token))).getId();
    }

    private Long saveRaw(User user, String encryptedToken) {
        return tokens.saveAndFlush(AppleRefreshToken.create(user, WEB, encryptedToken)).getId();
    }

    private List<Long> remainingIds() {
        return tokens.findAll().stream().map(AppleRefreshToken::getId).toList();
    }

    private static Revocation read(ClientRequest request) {
        assertThat(request.url()).hasToString("https://appleid.apple.com/auth/revoke");
        var sent = new MockClientHttpRequest(request.method(), request.url());
        request.writeTo(sent, ExchangeStrategies.withDefaults()).block();
        var form = UriComponentsBuilder.newInstance().query(sent.getBodyAsString().block()).build().getQueryParams();
        return new Revocation(form.getFirst("token"), form.getFirst("client_id"));
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class AppleClientConfiguration {
        @Bean
        @Primary
        WebClient appleTestWebClient(ExchangeFunction exchange) {
            return WebClient.builder().exchangeFunction(exchange).build();
        }
    }
}
