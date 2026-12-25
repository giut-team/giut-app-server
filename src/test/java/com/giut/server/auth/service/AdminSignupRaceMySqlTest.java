package com.giut.server.auth.service;

import com.giut.server.auth.security.JwtProvider;
import com.giut.server.user.entity.User;
import com.giut.server.user.repository.UserRepository;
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
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.password.PasswordEncoder;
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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 한 관리자가 같은 이메일로 관리자 만들기를 동시에 두 번 요청할 때를 MySQL의 실제 행 잠금으로 확인한다.
 * 관리자끼리의 이메일 중복은 DB 제약이 아니라 요청한 관리자의 잠금이 막는다.
 * 직접 켤 때만 실행한다. 폐기용 스키마이므로 공유 DB를 가리키면 안 된다.
 */
@EnabledIfEnvironmentVariable(named = "GIUT_AUTH_MYSQL_TEST", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33399/giut_admin_signup_race_test?createDatabaseIfNotExist=true&useSSL=false&allowPublicKeyRetrieval=true",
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
class AdminSignupRaceMySqlTest {

    private static final String NEW_EMAIL = "new-admin@example.com";
    private static final String PASSWORD = "Test-password-123!";

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository users;
    @Autowired private JwtProvider jwt;
    @Autowired private PasswordEncoder encoder;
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
    void sameAdminCreatingTheSameEmailTwiceAtOnceCreatesOneAdminWhoCanLogin() throws Exception {
        User requester = users.save(User.createAdmin("admin@example.com", encoder.encode(PASSWORD), "기존 관리자"));
        String token = jwt.generateAccessToken(requester);

        CompletableFuture<MockHttpServletResponse> first = CompletableFuture.supplyAsync(() -> signUp(token), executor);
        CompletableFuture<MockHttpServletResponse> second = CompletableFuture.supplyAsync(() -> signUp(token), executor);
        List<MockHttpServletResponse> responses =
                List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS));

        assertThat(responses).extracting(MockHttpServletResponse::getStatus).containsExactlyInAnyOrder(200, 409);
        assertThat(gate.sawLockWait()).as("두 번째 요청이 잠금을 기다렸는지").isTrue();
        assertThat(users.findAll()).filteredOn(user -> user.getEmail().equals(NEW_EMAIL))
                .singleElement().extracting(User::getRole).isEqualTo(User.Role.ADMIN);
        mvc.perform(post("/api/admin/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"%s\",\"password\":\"%s\"}".formatted(NEW_EMAIL, PASSWORD)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.email").value(NEW_EMAIL));
    }

    private MockHttpServletResponse signUp(String token) {
        try {
            return mvc.perform(post("/api/admin/auth/signup").contentType(MediaType.APPLICATION_JSON)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                            .content("""
                                    {"email":"%s","password":"%s","confirmPassword":"%s","nickname":"새 관리자"}
                                    """.formatted(NEW_EMAIL, PASSWORD, PASSWORD)))
                    .andReturn().getResponse();
        } catch (Exception e) {
            throw new IllegalStateException("관리자 만들기 요청 실패", e);
        }
    }

    /**
     * 먼저 이메일을 확인한 요청을 저장하기 전에 세워 둔다. 다른 요청이 잠금을 기다리는 것이 보이면 다시 보낸다.
     * 잠금이 없으면 다른 요청도 이메일 확인을 통과하므로, 그때도 보내서 둘 다 저장되게 한다.
     */
    static class RaceGate {
        private final DataSource dataSource;
        private final AtomicInteger emailChecks = new AtomicInteger();
        private volatile boolean sawLockWait;

        RaceGate(DataSource dataSource) {
            this.dataSource = dataSource;
        }

        boolean sawLockWait() {
            return sawLockWait;
        }

        void onEmailCheckFinished() throws Exception {
            if (emailChecks.incrementAndGet() > 1) {
                return;
            }
            long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            while (System.nanoTime() < deadline) {
                sawLockWait = isWaitingForUserLock();
                if (sawLockWait || emailChecks.get() > 1) {
                    return;
                }
                Thread.sleep(25);
            }
            throw new IllegalStateException("다른 요청이 잠금에도 이메일 확인에도 도착하지 않았다");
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
                                    if (method.getName().equals("existsByEmailAndRole")) {
                                        gate.getObject().onEmailCheckFinished();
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
