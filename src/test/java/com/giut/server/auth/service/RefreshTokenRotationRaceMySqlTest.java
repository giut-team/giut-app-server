package com.giut.server.auth.service;

import com.giut.server.auth.repository.LoginSessionRepository;
import com.giut.server.auth.security.JwtProvider;
import com.giut.server.user.repository.UserRepository;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import javax.sql.DataSource;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 같은 리프레시 토큰으로 동시에 갱신해도 로그인이 끊기지 않는지 MySQL의 실제 행 잠금으로 확인한다.
 * 직접 켤 때만 실행한다. 폐기용 스키마이므로 공유 DB를 가리키면 안 된다.
 */
@EnabledIfEnvironmentVariable(named = "GIUT_AUTH_MYSQL_TEST", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33399/giut_refresh_rotation_race_test?createDatabaseIfNotExist=true&useSSL=false&allowPublicKeyRetrieval=true",
        "spring.datasource.username=root", "spring.datasource.password=giut-local-test",
        "spring.datasource.driver-class-name=com.mysql.cj.jdbc.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.MySQLDialect",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.flyway.enabled=false",
        "jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "jwt.expiration-time=3600000", "jwt.refresh-expiration-time=1209600000",
        "DISCORD_ALERT_WEBHOOK_URL=", "DISCORD_SLOW_API_WEBHOOK_URL=",
        "DISCORD_PROFILE_REPORT_WEBHOOK_URL=", "DISCORD_SLOW_API_ENABLED=false",
        "DISCORD_PROFILE_REPORT_ENABLED=false",
        "app.ai-extraction.jobs.worker-enabled=false", "app.push.worker-enabled=false"
})
class RefreshTokenRotationRaceMySqlTest {

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository users;
    @Autowired private KakaoAccountService kakaoAccounts;
    @Autowired private JwtProvider jwt;
    @Autowired private RaceGate gate;

    private final ExecutorService executor = Executors.newFixedThreadPool(2);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @AfterEach
    void cleanUp() {
        executor.shutdownNow();
        users.deleteAll();
    }

    @Test
    void sameTokenTwiceAtOnceRotatesOnceAndBothReceivedTokensKeepWorking() throws Exception {
        String token = kakaoAccounts.login(new KakaoUserInfo("kakao", "student@example.com", "학생")).getRefreshToken();

        CompletableFuture<MockHttpServletResponse> first = CompletableFuture.supplyAsync(() -> refresh(token), executor);
        CompletableFuture<MockHttpServletResponse> second = CompletableFuture.supplyAsync(() -> refresh(token), executor);
        List<MockHttpServletResponse> responses =
                List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS));

        assertThat(responses).extracting(MockHttpServletResponse::getStatus).containsExactly(200, 200);
        assertThat(gate.sawLockWait()).as("두 번째 요청이 잠금을 기다렸는지").isTrue();
        assertThat(responses).extracting(response -> jwt.readRefreshToken(refreshToken(response)).sequence())
                .as("순번은 한 번만 오른다").containsExactly(2L, 2L);
        for (MockHttpServletResponse response : responses) {
            assertThat(refresh(refreshToken(response)).getStatus()).isEqualTo(200);
        }
    }

    private MockHttpServletResponse refresh(String refreshToken) {
        try {
            return mvc.perform(post("/api/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                    .content("{\"refreshToken\":\"" + refreshToken + "\"}")).andReturn().getResponse();
        } catch (Exception e) {
            throw new IllegalStateException("갱신 요청 실패", e);
        }
    }

    private static String refreshToken(MockHttpServletResponse response) {
        try {
            return JsonParser.parseString(response.getContentAsString()).getAsJsonObject().get("refreshToken").getAsString();
        } catch (Exception e) {
            throw new IllegalStateException("갱신 응답에 리프레시 토큰이 없다", e);
        }
    }

    /**
     * 로그인 기록을 잠그고 먼저 읽은 요청을 세워 둔다. 다른 요청이 잠금을 기다리는 것이 보이면 다시 보낸다.
     * 잠금이 없으면 다른 요청도 기록을 읽으므로, 그때도 보내서 잠금 확인에서 실패하게 한다.
     */
    static class RaceGate {
        private final DataSource dataSource;
        private final AtomicInteger reads = new AtomicInteger();
        private volatile boolean sawLockWait;

        RaceGate(DataSource dataSource) {
            this.dataSource = dataSource;
        }

        boolean sawLockWait() {
            return sawLockWait;
        }

        void onSessionLocked() throws Exception {
            if (reads.incrementAndGet() > 1) {
                return;
            }
            long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            while (System.nanoTime() < deadline) {
                sawLockWait = isWaitingForSessionLock();
                if (sawLockWait || reads.get() > 1) {
                    return;
                }
                Thread.sleep(25);
            }
            throw new IllegalStateException("다른 요청이 잠금에도 기록 조회에도 도착하지 않았다");
        }

        private boolean isWaitingForSessionLock() throws SQLException {
            try (Connection connection = dataSource.getConnection();
                 Statement statement = connection.createStatement();
                 ResultSet rows = statement.executeQuery("""
                         SELECT COUNT(*) FROM performance_schema.data_locks
                         WHERE object_schema = DATABASE() AND object_name = 'login_sessions' AND lock_status = 'WAITING'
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
        static BeanPostProcessor gatedLoginSessionRepository(ObjectProvider<RaceGate> gate) {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String beanName) {
                    if (!(bean instanceof LoginSessionRepository)) {
                        return bean;
                    }
                    return Proxy.newProxyInstance(LoginSessionRepository.class.getClassLoader(),
                            new Class<?>[]{LoginSessionRepository.class}, (proxy, method, args) -> {
                                try {
                                    Object result = method.invoke(bean, args);
                                    if (method.getName().equals("findByIdForUpdate")) {
                                        gate.getObject().onSessionLocked();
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
