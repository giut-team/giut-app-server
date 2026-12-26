package com.giut.server.auth.service;

import com.giut.server.user.entity.User;
import com.giut.server.user.repository.UserRepository;
import com.giut.server.user.service.UserWithdrawalService;
import com.giut.server.user.support.PersonalDataFixture;
import com.google.gson.JsonParser;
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
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 같은 신규 회원의 첫 카카오 로그인이 동시에 들어올 때를 MySQL의 실제 unique 제약으로 확인한다.
 * 두 요청이 모두 "회원이 없다"는 조회 결과를 받은 뒤 저장하도록, 회원 조회가 끝난 자리에서 서로를 기다리게 한다.
 * 운영과 같은 요청 단위 EntityManager(Open Session In View)에서 재시도가 동작하는지 보려고 컨트롤러로 요청한다.
 * 직접 켤 때만 실행한다. 폐기용 스키마이므로 공유 DB를 가리키면 안 된다.
 */
@EnabledIfEnvironmentVariable(named = "GIUT_AUTH_MYSQL_TEST", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33399/giut_kakao_login_race_test?createDatabaseIfNotExist=true&useSSL=false&allowPublicKeyRetrieval=true",
        "spring.datasource.username=root", "spring.datasource.password=giut-local-test",
        "spring.datasource.driver-class-name=com.mysql.cj.jdbc.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.MySQLDialect",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.flyway.enabled=false",
        "jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "jwt.expiration-time=3600000", "jwt.refresh-expiration-time=1209600000",
        "KAKAO_APP_ID=1234", "app.oauth.success-redirect-uri=https://web.example.com/",
        "DISCORD_ALERT_WEBHOOK_URL=", "DISCORD_SLOW_API_WEBHOOK_URL=",
        "DISCORD_PROFILE_REPORT_WEBHOOK_URL=", "DISCORD_SLOW_API_ENABLED=false",
        "DISCORD_PROFILE_REPORT_ENABLED=false"
})
class KakaoFirstLoginRaceMySqlTest {

    private static final String MOBILE_LOGIN = "/api/oauth/kakao/mobile";
    private static final String TOKEN_INFO = "https://kapi.kakao.com/v1/user/access_token_info";
    private static final String USER_INFO = "https://kapi.kakao.com/v2/user/me";

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository users;
    @Autowired private RaceGate gate;
    @Autowired private UserWithdrawalService withdrawals;
    @Autowired private EntityManager em;
    @Autowired private TransactionTemplate transactions;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private ExchangeFunction exchange;

    private final ExecutorService executor = Executors.newFixedThreadPool(2);
    private MockMvc mvc;
    private PersonalDataFixture personalData;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        personalData = new PersonalDataFixture(em, transactions, jdbc);
        gate.arm();
    }

    @AfterEach
    void cleanUp() {
        gate.disarm();
        executor.shutdownNow();
        personalData.deleteAll();
        users.deleteAll();
    }

    @Test
    void sameNewKakaoAccountLoggingInTwiceAtOnceCreatesOneMember() throws Exception {
        stubKakaoAccount("token-a", "1001", "student@example.com");

        List<MockHttpServletResponse> responses = loginConcurrently("token-a", "token-a");

        assertThat(responses).extracting(MockHttpServletResponse::getStatus).containsExactly(200, 200);
        assertThat(memberId(responses.get(0))).isEqualTo(memberId(responses.get(1)));
        assertThat(users.count()).isEqualTo(1);
        assertThat(gate.providerLookups()).as("충돌한 요청이 다시 조회했는지").isEqualTo(3);
    }

    @Test
    void differentKakaoAccountsWithSameEmailAtOnceCreateTwoMembers() throws Exception {
        stubKakaoAccount("token-a", "1001", "shared@example.com");
        stubKakaoAccount("token-b", "1002", "shared@example.com");

        List<MockHttpServletResponse> responses = loginConcurrently("token-a", "token-b");

        assertThat(responses).extracting(MockHttpServletResponse::getStatus).containsExactly(200, 200);
        assertThat(memberId(responses.get(0))).isNotEqualTo(memberId(responses.get(1)));
        assertThat(users.count()).isEqualTo(2);
        assertThat(gate.providerLookups()).as("재시도 없이 한 번씩 조회").isEqualTo(2);
    }

    /**
     * 두 로그인이 모두 예전 회원의 같은 행들을 지우려 한다. 잠그는 순서가 어긋나면 교착으로 한쪽이 500이 된다.
     * 행이 몇 개뿐이면 MySQL이 다른 실행 계획을 골라 교착이 드러나지 않으므로 다른 회원의 포트폴리오도 넣는다.
     */
    @ParameterizedTest(name = "정보를 지우지 않던 때 탈퇴 {0}")
    @ValueSource(booleans = {false, true})
    void withdrawnKakaoAccountLoggingInTwiceAtOnceJoinsAsOneNewMember(boolean withdrawnBeforeErasure) throws Exception {
        // 앞 테스트가 지운 행과 unique 값이 같으면 다른 테스트에서도 deadlock이 나므로 경우마다 다른 ID를 쓴다.
        String kakaoId = withdrawnBeforeErasure ? "2001" : "2002";
        User old = users.saveAndFlush(
                User.createOAuthUser("student@example.com", "학생", User.OAuthProvider.KAKAO, kakaoId));
        personalData.save(old.getId(), old.getId());
        personalData.saveOtherMembersPortfolios();
        long membersBefore = users.count();
        if (withdrawnBeforeErasure) {
            old = users.findById(old.getId()).orElseThrow();
            ReflectionTestUtils.setField(old, "status", User.Status.DELETED);
            users.saveAndFlush(old);
        } else {
            withdrawals.withdraw(old.getId());
        }
        stubKakaoAccount("token-a", kakaoId, "student@example.com");

        List<MockHttpServletResponse> responses = loginConcurrently("token-a", "token-a");

        assertThat(responses).extracting(MockHttpServletResponse::getStatus).containsExactly(200, 200);
        assertThat(memberId(responses.get(0))).isEqualTo(memberId(responses.get(1))).isNotEqualTo(old.getId());
        assertThat(users.count()).isEqualTo(membersBefore + 1);
        assertThat(users.findById(old.getId()).orElseThrow().getKakaoId()).isNull();
        assertThat(personalData.ownedRows(old.getId())).allSatisfy((table, rows) -> assertThat(rows).as(table).isEmpty());
    }

    private List<MockHttpServletResponse> loginConcurrently(String firstToken, String secondToken) throws Exception {
        CompletableFuture<MockHttpServletResponse> first = CompletableFuture.supplyAsync(() -> login(firstToken), executor);
        CompletableFuture<MockHttpServletResponse> second = CompletableFuture.supplyAsync(() -> login(secondToken), executor);
        return List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS));
    }

    private MockHttpServletResponse login(String kakaoToken) {
        try {
            return mvc.perform(post(MOBILE_LOGIN).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"kakaoAccessToken\":\"" + kakaoToken + "\"}"))
                    .andReturn().getResponse();
        } catch (Exception e) {
            throw new IllegalStateException("모바일 로그인 요청 실패", e);
        }
    }

    private long memberId(MockHttpServletResponse response) throws Exception {
        return JsonParser.parseString(response.getContentAsString()).getAsJsonObject().get("id").getAsLong();
    }

    private void stubKakaoAccount(String kakaoToken, String kakaoId, String email) {
        stub(kakaoToken, TOKEN_INFO, "{\"app_id\":1234,\"expires_in\":3600,\"id\":" + kakaoId + "}");
        stub(kakaoToken, USER_INFO,
                "{\"id\":" + kakaoId + ",\"kakao_account\":{\"email\":\"" + email + "\"},\"properties\":{\"nickname\":\"학생\"}}");
    }

    private void stub(String kakaoToken, String url, String body) {
        when(exchange.exchange(argThat(request -> request != null
                && url.equals(request.url().toString())
                && ("Bearer " + kakaoToken).equals(request.headers().getFirst(HttpHeaders.AUTHORIZATION)))))
                .thenAnswer(invocation -> Mono.just(ClientResponse.create(HttpStatus.OK)
                        .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE).body(body).build()));
    }

    /** 처음 두 번의 회원 조회가 결과를 받은 뒤 서로를 기다리게 해 두 요청 모두 저장 직전까지 가게 하고, 조회 횟수를 센다. */
    static class RaceGate {
        private final AtomicInteger providerLookups = new AtomicInteger();
        private volatile CyclicBarrier barrier;

        void arm() {
            providerLookups.set(0);
            barrier = new CyclicBarrier(2);
        }

        void disarm() {
            barrier = null;
        }

        int providerLookups() {
            return providerLookups.get();
        }

        void onProviderLookupFinished() {
            CyclicBarrier current = barrier;
            if (current == null || providerLookups.incrementAndGet() > 2) {
                return;
            }
            try {
                current.await(10, TimeUnit.SECONDS);
            } catch (Exception e) {
                throw new IllegalStateException("두 요청이 회원 조회 뒤에서 만나지 못했다", e);
            }
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class RaceConfiguration {
        @Bean
        @Primary
        WebClient kakaoTestWebClient(ExchangeFunction exchange) {
            return WebClient.builder().exchangeFunction(exchange).build();
        }

        @Bean
        RaceGate raceGate() {
            return new RaceGate();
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
                                    if (method.getName().equals("findByKakaoId")) {
                                        gate.getObject().onProviderLookupFinished();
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
