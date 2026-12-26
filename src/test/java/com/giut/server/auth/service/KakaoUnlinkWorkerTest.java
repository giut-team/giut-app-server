package com.giut.server.auth.service;

import com.giut.server.auth.security.JwtProvider;
import com.giut.server.user.entity.User;
import com.giut.server.user.repository.UserRepository;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 탈퇴한 회원의 카카오 연결 해제. 가짜 카카오 응답을 쓰고, 1분을 기다리지 않도록 예약 메서드를 직접 부른다. */
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:giut_kakao_unlink;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.flyway.enabled=false",
        "spring.jpa.show-sql=false", "jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "jwt.expiration-time=3600000", "jwt.refresh-expiration-time=1209600000",
        "kakao.admin-key=" + KakaoUnlinkWorkerTest.ADMIN_KEY,
        "DISCORD_ALERT_WEBHOOK_URL=", "DISCORD_SLOW_API_WEBHOOK_URL=",
        "DISCORD_PROFILE_REPORT_WEBHOOK_URL=", "DISCORD_SLOW_API_ENABLED=false",
        "DISCORD_PROFILE_REPORT_ENABLED=false",
        // 2초마다 DB를 읽는 작업자가 측정 순간 커넥션을 잡으면 active 커넥션 수가 흔들린다.
        "app.ai-extraction.jobs.worker-enabled=false", "app.push.worker-enabled=false",
        "logging.level.org.hibernate.SQL=OFF", "logging.level.org.hibernate.orm.jdbc.bind=OFF"
})
class KakaoUnlinkWorkerTest {

    static final String ADMIN_KEY = "secret-admin-key";
    private static final String MEMBER_ID = "1234567890123456701";
    private static final String FAILING_ID = "1234567890123456702";
    private static final String NOT_LINKED_ID = "1234567890123456703";
    private static final String LAST_ID = "1234567890123456704";

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository users;
    @Autowired private KakaoService kakaoService;
    @Autowired private KakaoAccountService kakaoAccounts;
    @Autowired private KakaoUnlinkWorker worker;
    @Autowired private JwtProvider jwt;
    @Autowired private DataSource dataSource;
    @Autowired private List<ScheduledTaskHolder> scheduledTasks;
    @MockitoBean private ExchangeFunction exchange;

    /** 카카오가 연결 해제를 요청받은 회원번호. */
    private final List<String> requested = new CopyOnWriteArrayList<>();
    private volatile Function<String, ClientResponse> kakao = providerId -> respond(200, "{\"id\":" + providerId + "}");

    @BeforeEach
    void setUp() {
        when(exchange.exchange(any())).thenAnswer(invocation -> {
            String providerId = readTargetId(invocation.getArgument(0));
            requested.add(providerId);
            return Mono.just(kakao.apply(providerId));
        });
    }

    @AfterEach
    void cleanUp() {
        users.deleteAll();
    }

    @Test
    void unlinksWithdrawnKakaoMemberOnceAfterWithdrawalAndLeavesOtherMembersAlone() throws Exception {
        User member = member(User.OAuthProvider.KAKAO, MEMBER_ID, User.Status.ACTIVE);
        member(User.OAuthProvider.KAKAO, "active", User.Status.ACTIVE);
        member(User.OAuthProvider.KAKAO, "suspended", User.Status.SUSPENDED);
        member(User.OAuthProvider.APPLE, "apple", User.Status.DELETED);
        users.saveAndFlush(User.createAdmin("admin@example.com", "hash", "관리자"));

        MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build()
                .perform(delete("/api/users/me").servletPath("/api/users/me")
                        .header("Authorization", "Bearer " + jwt.generateAccessToken(member)))
                .andExpect(status().isNoContent());
        assertThat(requested).as("탈퇴 API는 카카오를 부르지 않는다").isEmpty();
        User withdrawn = users.findById(member.getId()).orElseThrow();

        worker.unlinkWithdrawnMembers();
        worker.unlinkWithdrawnMembers();

        assertThat(requested).containsExactly(MEMBER_ID);
        assertThat(users.findAll()).filteredOn(user -> user.getKakaoUnlinkedAt() != null)
                .singleElement().satisfies(unlinked -> {
                    assertThat(unlinked.getId()).isEqualTo(member.getId());
                    assertThat(unlinked.getStatus()).isEqualTo(User.Status.DELETED);
                    assertThat(unlinked.getUpdatedAt()).isEqualTo(withdrawn.getUpdatedAt());
                    assertThat(unlinked.getKakaoId()).isNull();
                });
    }

    @Test
    void unlinksKakaoLinkedLaterToAppleMemberByKakaoId() {
        User member = member(User.OAuthProvider.APPLE, "apple-id", User.Status.DELETED);
        ReflectionTestUtils.setField(member, "kakaoId", MEMBER_ID);
        users.saveAndFlush(member);

        worker.unlinkWithdrawnMembers();

        assertThat(requested).containsExactly(MEMBER_ID);
        assertThat(users.findById(member.getId()).orElseThrow().getKakaoUnlinkedAt()).isNotNull();
    }

    @Test
    void failedMemberDoesNotBlockLaterOnesAndOnlyThatMemberIsRetried(CapturedOutput output) {
        User erased = member(User.OAuthProvider.KAKAO, FAILING_ID, User.Status.DELETED);
        erased.erasePersonalInfo();
        Long failing = users.saveAndFlush(erased).getId();
        member(User.OAuthProvider.KAKAO, NOT_LINKED_ID, User.Status.DELETED);
        member(User.OAuthProvider.KAKAO, LAST_ID, User.Status.DELETED);
        kakao = providerId -> switch (providerId) {
            case FAILING_ID -> respond(403, "{\"msg\":\"appKey = " + ADMIN_KEY + ", id = " + FAILING_ID + "\",\"code\":-3}");
            case NOT_LINKED_ID -> respond(400, "{\"msg\":\"not registered\",\"code\":-101}");
            default -> respond(200, "{\"id\":" + providerId + "}");
        };

        worker.unlinkWithdrawnMembers();

        assertThat(requested).containsExactly(FAILING_ID, NOT_LINKED_ID, LAST_ID);
        assertThat(users.findAll()).filteredOn(user -> user.getKakaoUnlinkedAt() == null)
                .extracting(User::getId).containsExactly(failing);
        assertThat(users.findById(failing).orElseThrow().getKakaoId()).isEqualTo(FAILING_ID);

        requested.clear();
        kakao = providerId -> respond(200, "{\"id\":" + providerId + "}");
        worker.unlinkWithdrawnMembers();

        assertThat(requested).containsExactly(FAILING_ID);
        assertThat(users.findById(failing).orElseThrow().getKakaoUnlinkedAt()).isNotNull();
        assertThat(users.findById(failing).orElseThrow().getKakaoId()).isNull();
        assertThat(output.getAll()).contains("will be retried. userId=" + failing)
                .doesNotContain(ADMIN_KEY, FAILING_ID, NOT_LINKED_ID, LAST_ID);
    }

    @Test
    void memberWhoRejoinsWhileEarlierMemberIsUnlinkedKeepsKakaoLink() {
        User first = member(User.OAuthProvider.KAKAO, MEMBER_ID, User.Status.DELETED);
        User second = member(User.OAuthProvider.KAKAO, LAST_ID, User.Status.DELETED);
        List.of(first, second).forEach(User::erasePersonalInfo);
        users.saveAllAndFlush(List.of(first, second));
        kakao = providerId -> {
            if (providerId.equals(MEMBER_ID)) {
                kakaoAccounts.login(new KakaoUserInfo(LAST_ID, "rejoined@example.com", "재가입"));
            }
            return respond(200, "{\"id\":" + providerId + "}");
        };

        worker.unlinkWithdrawnMembers();

        assertThat(requested).containsExactly(MEMBER_ID);
        assertThat(users.findByKakaoId(LAST_ID)).get().satisfies(rejoined -> {
            assertThat(rejoined.getId()).isNotEqualTo(second.getId());
            assertThat(rejoined.getStatus()).isEqualTo(User.Status.ACTIVE);
            assertThat(rejoined.getKakaoUnlinkedAt()).isNull();
        });
        assertThat(users.findById(first.getId())).get().satisfies(unlinked -> {
            assertThat(unlinked.getKakaoUnlinkedAt()).isNotNull();
            assertThat(unlinked.getKakaoId()).isNull();
        });
    }

    @Test
    void scheduledRunWaitsForKakaoOnItsOwnThreadWithoutConnectionAndDoesNotOverlap() throws Exception {
        Long member = member(User.OAuthProvider.KAKAO, MEMBER_ID, User.Status.DELETED).getId();
        var pool = dataSource.unwrap(HikariDataSource.class).getHikariPoolMXBean();
        var kakaoCalled = new CountDownLatch(1);
        var kakaoAnswers = new CountDownLatch(1);
        List<String> threads = new CopyOnWriteArrayList<>();
        AtomicInteger connections = new AtomicInteger(-1);
        kakao = providerId -> {
            threads.add(Thread.currentThread().getName());
            connections.set(pool.getActiveConnections());
            kakaoCalled.countDown();
            awaitQuietly(kakaoAnswers);
            return respond(200, "{\"id\":" + providerId + "}");
        };
        AtomicInteger lookups = new AtomicInteger();
        UserRepository repository = mock(UserRepository.class, invocation -> {
            if (invocation.getMethod().getName().startsWith("findByStatusAndKakaoId")) {
                lookups.incrementAndGet();
            }
            return invocation.getMethod().invoke(users, invocation.getArguments());
        });
        var enabledWorker = new KakaoUnlinkWorker(repository, kakaoService, ADMIN_KEY, true);
        try {
            enabledWorker.scheduledUnlink();
            assertThat(kakaoCalled.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(kakaoAnswers.getCount()).as("예약 메서드는 카카오 응답 전에 끝난다").isEqualTo(1);
            enabledWorker.scheduledUnlink();
            kakaoAnswers.countDown();

            await().atMost(Duration.ofSeconds(5))
                    .until(() -> users.findById(member).orElseThrow().getKakaoUnlinkedAt() != null);
            assertThat(threads).containsExactly("kakao-unlink");
            assertThat(connections).as("카카오 응답을 기다리는 동안 active 커넥션").hasValue(0);
            // 겹친 예약이 뒤에 쌓였다면 앞 실행이 끝난 뒤 한 번 더 조회한다.
            await().during(Duration.ofMillis(300)).atMost(Duration.ofSeconds(2)).until(() -> lookups.get() == 1);
        } finally {
            kakaoAnswers.countDown();
            enabledWorker.shutdown();
        }
    }

    @Test
    void failedLookupDoesNotStopTheNextScheduledRun() {
        AtomicInteger lookups = new AtomicInteger();
        UserRepository repository = mock(UserRepository.class);
        when(repository.findByStatusAndKakaoIdIsNotNullAndKakaoUnlinkedAtIsNullOrderById(
                User.Status.DELETED)).thenAnswer(invocation -> {
            if (lookups.incrementAndGet() == 1) {
                throw new QueryTimeoutException("DB 응답 없음");
            }
            return List.of();
        });
        var enabledWorker = new KakaoUnlinkWorker(repository, kakaoService, ADMIN_KEY, true);
        try {
            await().atMost(Duration.ofSeconds(5)).until(() -> {
                enabledWorker.scheduledUnlink();
                return lookups.get() >= 2;
            });
        } finally {
            enabledWorker.shutdown();
        }
    }

    @ParameterizedTest(name = "kakao.admin-key=[{0}], {1} -> 실행 {2}")
    @CsvSource({
            ADMIN_KEY + ", '', true",
            "' ', '', false",
            ADMIN_KEY + ", kakao.unlink.worker-enabled=false, false",
    })
    void scheduledRunNeedsAdminKeyAndIsOnUnlessTurnedOff(String adminKey, String workerSetting, boolean runs) {
        UserRepository repository = mock(UserRepository.class);
        // 설정 파일을 읽지 않는 컨텍스트라서, 여기에 적지 않은 설정은 코드의 기본값을 쓴다.
        new ApplicationContextRunner()
                .withBean(UserRepository.class, () -> repository)
                .withBean(KakaoService.class, () -> kakaoService)
                .withUserConfiguration(KakaoUnlinkWorker.class)
                .withPropertyValues("kakao.admin-key=" + adminKey, workerSetting)
                .run(server -> {
                    var configuredWorker = server.getBean(KakaoUnlinkWorker.class);
                    configuredWorker.scheduledUnlink();
                    var executor = (ExecutorService) ReflectionTestUtils.getField(configuredWorker, "executor");
                    executor.shutdown();
                    assertThat(executor.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
                });

        verify(repository, times(runs ? 1 : 0)).findByStatusAndKakaoIdIsNotNullAndKakaoUnlinkedAtIsNullOrderById(
                User.Status.DELETED);
    }

    @Test
    void isScheduledEveryMinute() {
        assertThat(scheduledTasks).flatExtracting(ScheduledTaskHolder::getScheduledTasks)
                .filteredOn(task -> task.toString().endsWith("KakaoUnlinkWorker.scheduledUnlink"))
                .singleElement().satisfies(task -> assertThat(task.getTask()).isInstanceOfSatisfying(FixedDelayTask.class,
                        fixedDelay -> assertThat(fixedDelay.getIntervalDuration()).isEqualTo(Duration.ofMinutes(1))));
    }

    private User member(User.OAuthProvider provider, String providerId, User.Status status) {
        User user = User.createOAuthUser(provider + "-" + users.count() + "@example.com", "회원", provider, providerId);
        ReflectionTestUtils.setField(user, "status", status);
        return users.saveAndFlush(user);
    }

    private static String readTargetId(ClientRequest request) {
        assertThat(request.url()).hasToString("https://kapi.kakao.com/v1/user/unlink");
        var sent = new MockClientHttpRequest(request.method(), request.url());
        request.writeTo(sent, ExchangeStrategies.withDefaults()).block();
        return UriComponentsBuilder.newInstance().query(sent.getBodyAsString().block()).build()
                .getQueryParams().getFirst("target_id");
    }

    private static ClientResponse respond(int status, String body) {
        return ClientResponse.create(HttpStatus.valueOf(status))
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE).body(body).build();
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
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
