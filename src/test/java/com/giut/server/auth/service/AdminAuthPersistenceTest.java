package com.giut.server.auth.service;

import com.giut.server.auth.dto.request.SignUpRequest;
import com.giut.server.auth.repository.LoginSessionRepository;
import com.giut.server.auth.security.JwtProvider;
import com.giut.server.global.exception.ForbiddenException;
import com.giut.server.user.entity.User;
import com.giut.server.user.repository.UserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Uses real security filters, JWT, service commits and an isolated H2 database, not a shared DB. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:giut_admin_auth;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.flyway.enabled=false",
        "spring.jpa.show-sql=false", "jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "jwt.expiration-time=3600000", "jwt.refresh-expiration-time=1209600000",
        "DISCORD_ALERT_WEBHOOK_URL=", "DISCORD_SLOW_API_WEBHOOK_URL=",
        "DISCORD_PROFILE_REPORT_WEBHOOK_URL=", "DISCORD_SLOW_API_ENABLED=false",
        "DISCORD_PROFILE_REPORT_ENABLED=false",
        "logging.level.org.hibernate.SQL=OFF", "logging.level.org.hibernate.orm.jdbc.bind=OFF"
})
class AdminAuthPersistenceTest {

    private static final String LOGIN = "/api/admin/auth/login";
    private static final String SIGNUP = "/api/admin/auth/signup";
    private static final String PASSWORD = "Test-password-123!";
    private static final String NEW_EMAIL = "new-admin@example.com";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final AtomicInteger LAST_CLIENT = new AtomicInteger();

    /** 로그인 실패 횟수는 서버에 남는다. 테스트끼리 이어지지 않게 테스트마다 다른 IP를 쓴다. */
    private final String clientIp = "203.0.113." + LAST_CLIENT.incrementAndGet();

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository users;
    @Autowired private LoginSessionRepository loginSessions;
    @Autowired private JwtProvider jwt;
    @Autowired private PasswordEncoder encoder;
    @Autowired private AuthService service;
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
    void anonymousSignupIsRejectedEvenWhenNoAdministratorExists() throws Exception {
        assertThat(users.count()).isZero();
        mvc.perform(signup(SIGNUP))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));
        assertThat(users.count()).isZero();
    }

    @ParameterizedTest
    @MethodSource("signupTransports")
    void activeAdminWithoutUniversityVerificationCanCreateAnotherAdmin(String path, boolean cookie) throws Exception {
        User admin = saveAdmin();
        assertThat(admin.getUniversityVerifiedAt()).isNull();
        mvc.perform(withTokenFromWeb(signup(path), jwt.generateAccessToken(admin), cookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value(NEW_EMAIL))
                .andExpect(jsonPath("$.role").value("ADMIN"))
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andExpect(jsonPath("$.accessToken").doesNotExist());

        User created = users.findByEmailAndRole(NEW_EMAIL, User.Role.ADMIN).orElseThrow();
        assertThat(created.getRole()).isEqualTo(User.Role.ADMIN);
        assertThat(created.getStatus()).isEqualTo(User.Status.ACTIVE);
        assertThat(created.getPasswordHash()).isNotEqualTo(PASSWORD);
        assertThat(encoder.matches(PASSWORD, created.getPasswordHash())).isTrue();
        assertThat(users.count()).isEqualTo(2);
        mvc.perform(login(NEW_EMAIL, PASSWORD)).andExpect(status().isOk());
    }

    @ParameterizedTest
    @MethodSource("studentRequests")
    void studentsCannotCreateAdminAccounts(String path, boolean verified, boolean cookie) throws Exception {
        User student = User.createOAuthUser("student@example.com", "학생", User.OAuthProvider.KAKAO, "admin-auth-student");
        if (verified) {
            student.verifyUniversityEmail("student@uos.ac.kr");
        }
        student = users.saveAndFlush(student);
        mvc.perform(withTokenFromWeb(signup(path), jwt.generateAccessToken(student), cookie))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
        assertThat(users.existsByEmailAndRole(NEW_EMAIL, User.Role.ADMIN)).isFalse();
        assertThat(users.count()).isEqualTo(1);
    }

    @ParameterizedTest
    @MethodSource("revokedAdminRequests")
    void oldAdminJwtCannotBypassCurrentDatabaseRoleOrStatus(
            String path, User.Role role, User.Status accountStatus) throws Exception {
        User admin = saveAdmin();
        String oldToken = jwt.generateAccessToken(admin);
        ReflectionTestUtils.setField(admin, "role", role);
        ReflectionTestUtils.setField(admin, "status", accountStatus);
        users.saveAndFlush(admin);

        mvc.perform(withToken(signup(path), oldToken, false))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
        assertThat(users.existsByEmailAndRole(NEW_EMAIL, User.Role.ADMIN)).isFalse();
    }

    @Test
    void jwtForRemovedAdministratorCannotCreateAccounts() throws Exception {
        User admin = saveAdmin();
        String token = jwt.generateAccessToken(admin);
        users.deleteById(admin.getId());
        mvc.perform(withTokenFromWeb(signup(SIGNUP), token, true))
                .andExpect(status().isForbidden());
        assertThat(users.count()).isZero();
    }

    @Test
    void directServiceCallAlsoRequiresAnActiveAdministrator() throws Exception {
        SignUpRequest request = JSON.readValue(signupBody(), SignUpRequest.class);
        assertThatThrownBy(() -> service.signUp(null, request)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.signUp(Long.MAX_VALUE, request)).isInstanceOf(ForbiddenException.class);
        User student = users.saveAndFlush(User.createOAuthUser(
                "direct@example.com", "학생", User.OAuthProvider.APPLE, "admin-auth-direct"));
        assertThatThrownBy(() -> service.signUp(student.getId(), request)).isInstanceOf(ForbiddenException.class);
        assertThat(users.existsByEmailAndRole(NEW_EMAIL, User.Role.ADMIN)).isFalse();
    }

    @Test
    void activeAdministratorCanLoginAnonymouslyAndReceivesValidTokens() throws Exception {
        User admin = saveAdmin();
        String body = mvc.perform(login(admin.getEmail(), PASSWORD))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("ADMIN"))
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        String accessToken = JSON.readTree(body).get("accessToken").asText();
        String refreshToken = JSON.readTree(body).get("refreshToken").asText();
        assertThat(jwt.validateToken(accessToken)).isTrue();
        assertThat(jwt.getTokenType(accessToken)).isEqualTo("access");
        assertThat(jwt.getUserIdAsLong(accessToken)).isEqualTo(admin.getId());
        assertThat(jwt.validateToken(refreshToken)).isTrue();
        assertThat(jwt.getTokenType(refreshToken)).isEqualTo("refresh");
        assertThat(loginSessions.count()).as("관리자 로그인 기록").isZero();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void unverifiedStudentTokenDoesNotPreventLoginWithRealAdminCredentials(boolean cookie) throws Exception {
        User admin = saveAdmin();
        User student = saveUnverifiedStudent();
        String studentToken = jwt.generateAccessToken(student);
        String body = mvc.perform(withToken(login(admin.getEmail(), PASSWORD), studentToken, cookie))
                .andExpect(status().isOk()).andExpect(jsonPath("$.role").value("ADMIN"))
                .andReturn().getResponse().getContentAsString();
        String adminToken = JSON.readTree(body).get("accessToken").asText();
        assertThat(jwt.validateToken(adminToken)).isTrue();
        assertThat(jwt.getTokenType(adminToken)).isEqualTo("access");
        assertThat(jwt.getUserIdAsLong(adminToken)).isEqualTo(admin.getId());
        assertThat(users.findById(student.getId()).orElseThrow().getRole()).isEqualTo(User.Role.STUDENT);
        assertThat(users.findById(student.getId()).orElseThrow().getUniversityVerifiedAt()).isNull();
        mvc.perform(withTokenFromWeb(signup(SIGNUP), studentToken, cookie)).andExpect(status().isForbidden());
        mvc.perform(withTokenFromWeb(post("/api/admin/alerts/discord/test").servletPath("/api/admin/alerts/discord/test"),
                        studentToken, cookie)).andExpect(status().isForbidden());
        assertThat(users.count()).isEqualTo(2);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void unverifiedStudentStillCannotLoginWithStudentCredentialsOrWrongAdminPassword(boolean cookie) throws Exception {
        User admin = saveAdmin();
        User student = saveUnverifiedStudent();
        String token = jwt.generateAccessToken(student);
        for (String email : java.util.List.of(student.getEmail(), admin.getEmail())) {
            String password = email.equals(admin.getEmail()) ? "wrong-password" : PASSWORD;
            mvc.perform(withToken(login(email, password), token, cookie))
                    .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value(401))
                    .andExpect(jsonPath("$.message").value("이메일 또는 비밀번호가 올바르지 않습니다."))
                    .andExpect(jsonPath("$.accessToken").doesNotExist());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void activeAdminTokenStillRequiresCorrectLoginCredentials(boolean cookie) throws Exception {
        User admin = saveAdmin();
        String token = jwt.generateAccessToken(admin);
        mvc.perform(withToken(login(admin.getEmail(), PASSWORD), token, cookie)).andExpect(status().isOk());
        mvc.perform(withToken(login(admin.getEmail(), "wrong-password"), token, cookie))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.accessToken").doesNotExist());
    }

    @ParameterizedTest
    @MethodSource("inactiveLoginRequesters")
    void staleTokenOfInactiveRevokedOrMissingOwnerDoesNotBlockPublicLogin(String accountStatus, boolean cookie)
            throws Exception {
        // 로그인은 자격 증명으로만 판단한다. 다른 기기 로그아웃·탈퇴로 쓸 수 없게 된 토큰이 남아 있어도 막지 않는다.
        User admin = saveAdmin();
        User student = saveUnverifiedStudent();
        String token = jwt.generateAccessToken(student);
        if (accountStatus.equals("MISSING")) {
            users.deleteById(student.getId());
        } else if (accountStatus.equals("REVOKED")) {
            student.bumpTokenVersion();
            users.saveAndFlush(student);
        } else {
            ReflectionTestUtils.setField(student, "status", User.Status.valueOf(accountStatus));
            users.saveAndFlush(student);
        }
        mvc.perform(withToken(login(admin.getEmail(), PASSWORD), token, cookie))
                .andExpect(status().isOk()).andExpect(jsonPath("$.role").value("ADMIN"));
        mvc.perform(withToken(login(admin.getEmail(), "wrong-password"), token, cookie))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.accessToken").doesNotExist());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void invalidAndRefreshTokensDoNotReplaceCredentialChecksAtPublicLogin(boolean cookie) throws Exception {
        User admin = saveAdmin();
        for (String token : java.util.List.of("invalid-token", jwt.generateRefreshToken(admin))) {
            mvc.perform(withToken(login(admin.getEmail(), PASSWORD), token, cookie))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.role").value("ADMIN"));
            mvc.perform(withToken(login(admin.getEmail(), "wrong-password"), token, cookie))
                    .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.accessToken").doesNotExist());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void unverifiedStudentLoginReachesRequestBodyValidation(boolean cookie) throws Exception {
        User student = saveUnverifiedStudent();
        mvc.perform(withToken(post(LOGIN).servletPath(LOGIN).contentType(MediaType.APPLICATION_JSON)
                        .content("{}"), jwt.generateAccessToken(student), cookie))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.accessToken").doesNotExist());
    }

    @ParameterizedTest
    @ValueSource(strings = {"SUSPENDED", "DELETED"})
    void inactiveAdministratorCannotLoginEvenWithCorrectPassword(String accountStatus) throws Exception {
        User admin = saveAdmin();
        ReflectionTestUtils.setField(admin, "status", User.Status.valueOf(accountStatus));
        users.saveAndFlush(admin);
        assertLoginRejected(admin.getEmail(), PASSWORD);
    }

    @Test
    void studentMissingAccountAndWrongPasswordUseTheSameLoginFailure() throws Exception {
        User admin = saveAdmin();
        User student = User.createAdmin("non-admin@example.com", encoder.encode(PASSWORD), "일반 사용자");
        ReflectionTestUtils.setField(student, "role", User.Role.STUDENT);
        users.saveAndFlush(student);
        assertLoginRejected(student.getEmail(), PASSWORD);
        assertLoginRejected("missing@example.com", PASSWORD);
        assertLoginRejected(admin.getEmail(), "wrong-password");
        ReflectionTestUtils.setField(admin, "passwordHash", null);
        users.saveAndFlush(admin);
        assertLoginRejected(admin.getEmail(), PASSWORD);
    }

    @ParameterizedTest
    @ValueSource(strings = {"admin@example.com", "missing@example.com"})
    void sixthLoginIsBlockedTheSameWayWhetherOrNotTheAdministratorExists(String email) throws Exception {
        saveAdmin();
        for (int i = 0; i < 5; i++) {
            // 대소문자만 바꿔도 같은 이메일로 센다.
            assertLoginRejected(i % 2 == 0 ? email : email.toUpperCase(), "wrong-password");
        }
        String retryAfter = mvc.perform(login(email, PASSWORD))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists(HttpHeaders.RETRY_AFTER))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value(429))
                .andExpect(jsonPath("$.message").value("로그인 시도 횟수를 초과했습니다. 잠시 후 다시 시도해 주세요."))
                .andExpect(jsonPath("$.accessToken").doesNotExist())
                .andReturn().getResponse().getHeader(HttpHeaders.RETRY_AFTER);
        assertThat(Long.parseLong(retryAfter)).isBetween(1700L, 1800L);
    }

    @Test
    void loginFailuresAreCountedPerRealIpHeaderOrConnectedAddress() throws Exception {
        saveAdmin();
        for (int i = 0; i < 5; i++) {
            mvc.perform(loginFrom("198.51.100.1", null, "wrong-password")).andExpect(status().isUnauthorized());
        }
        mvc.perform(loginFrom("198.51.100.1", null, PASSWORD)).andExpect(status().isTooManyRequests());
        mvc.perform(loginFrom("198.51.100.2", null, PASSWORD)).andExpect(status().isOk());
        // nginx 뒤에서는 연결한 주소가 모두 같으므로 X-Real-IP로 구분해야 한다.
        mvc.perform(loginFrom("198.51.100.1", "198.51.100.3", PASSWORD)).andExpect(status().isOk());
    }

    @Test
    void successfulLoginClearsEarlierFailures() throws Exception {
        User admin = saveAdmin();
        for (int round = 0; round < 2; round++) {
            for (int i = 0; i < 4; i++) {
                assertLoginRejected(admin.getEmail(), "wrong-password");
            }
            mvc.perform(login(admin.getEmail(), PASSWORD)).andExpect(status().isOk());
        }
    }

    @Test
    void apiDocsShowBothLoginSuccessAndRateLimitResponses() throws Exception {
        String responses = "$.paths['/api/admin/auth/login'].post.responses";
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andExpect(jsonPath(responses + "['429'].headers['Retry-After']").exists())
                .andExpect(jsonPath(responses + "['200'].content..['$ref']").value("#/components/schemas/LoginResponse"));
    }

    @Test
    void studentWithTheSameEmailBlocksNeitherAdminSignupNorAdminLogin() throws Exception {
        User admin = saveAdmin();
        User student = users.saveAndFlush(User.createOAuthUser(
                NEW_EMAIL, "학생", User.OAuthProvider.KAKAO, "admin-auth-same-email"));

        mvc.perform(withToken(signup(SIGNUP), jwt.generateAccessToken(admin), false)).andExpect(status().isOk());
        String body = mvc.perform(login(NEW_EMAIL, PASSWORD))
                .andExpect(status().isOk()).andExpect(jsonPath("$.role").value("ADMIN"))
                .andReturn().getResponse().getContentAsString();

        User created = users.findByEmailAndRole(NEW_EMAIL, User.Role.ADMIN).orElseThrow();
        assertThat(created.getId()).isNotEqualTo(student.getId());
        assertThat(jwt.getUserIdAsLong(JSON.readTree(body).get("accessToken").asText())).isEqualTo(created.getId());
        assertThat(users.count()).isEqualTo(3);
    }

    @Test
    void signupValidationAndDuplicateEmailStillRejectWithoutPartialWrites() throws Exception {
        User admin = saveAdmin();
        String token = jwt.generateAccessToken(admin);
        String path = "/api/admin/auth/signup";
        mvc.perform(withToken(post(path).servletPath(path).contentType(MediaType.APPLICATION_JSON)
                        .content(JSON.writeValueAsString(Map.of("email", NEW_EMAIL, "password", PASSWORD,
                                "confirmPassword", "different-password", "nickname", "새 관리자"))), token, false))
                .andExpect(status().isBadRequest());
        mvc.perform(withToken(post(path).servletPath(path).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"not-an-email\"}"), token, false))
                .andExpect(status().isBadRequest());
        assertThat(users.count()).isEqualTo(1);
        mvc.perform(withToken(signup(path), token, false)).andExpect(status().isOk());
        mvc.perform(withToken(signup(path), token, false))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(409));
        assertThat(users.count()).isEqualTo(2);
    }

    @Test
    void invalidOrRefreshTokenDoesNotAuthorizeSignup() throws Exception {
        User admin = saveAdmin();
        mvc.perform(withToken(signup(SIGNUP), "invalid-token", false)).andExpect(status().isUnauthorized());
        mvc.perform(withToken(signup(SIGNUP), jwt.generateRefreshToken(admin), false))
                .andExpect(status().isUnauthorized());
        assertThat(users.count()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void removedHyphenatedSignupPathReturnsNotFoundWithoutCreatingAnAccount(boolean cookie) throws Exception {
        User admin = saveAdmin();
        mvc.perform(withTokenFromWeb(signup("/api/admin/auth/sign-up"), jwt.generateAccessToken(admin), cookie))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(404));
        assertThat(users.existsByEmailAndRole(NEW_EMAIL, User.Role.ADMIN)).isFalse();
        assertThat(users.count()).isEqualTo(1);
    }

    private User saveAdmin() {
        return users.saveAndFlush(User.createAdmin("admin@example.com", encoder.encode(PASSWORD), "기존 관리자"));
    }

    private User saveUnverifiedStudent() {
        User student = User.createAdmin("login-student@example.com", encoder.encode(PASSWORD), "미인증 학생");
        ReflectionTestUtils.setField(student, "role", User.Role.STUDENT);
        return users.saveAndFlush(student);
    }

    private MockHttpServletRequestBuilder signup(String path) throws Exception {
        return post(path).servletPath(path).contentType(MediaType.APPLICATION_JSON).content(signupBody());
    }

    private String signupBody() throws Exception {
        return JSON.writeValueAsString(Map.of("email", NEW_EMAIL, "password", PASSWORD,
                "confirmPassword", PASSWORD, "nickname", "새 관리자"));
    }

    private MockHttpServletRequestBuilder login(String email, String password) throws Exception {
        return post(LOGIN).servletPath(LOGIN).contentType(MediaType.APPLICATION_JSON).header("X-Real-IP", clientIp)
                .content(JSON.writeValueAsString(Map.of("email", email, "password", password)));
    }

    private MockHttpServletRequestBuilder loginFrom(String connectedAddress, String realIp, String password)
            throws Exception {
        MockHttpServletRequestBuilder request = post(LOGIN).servletPath(LOGIN).contentType(MediaType.APPLICATION_JSON)
                .remoteAddress(connectedAddress)
                .content(JSON.writeValueAsString(Map.of("email", "admin@example.com", "password", password)));
        return realIp == null ? request : request.header("X-Real-IP", realIp);
    }

    private MockHttpServletRequestBuilder withToken(MockHttpServletRequestBuilder request, String token, boolean cookie) {
        return cookie ? request.cookie(new Cookie("giut_access_token", token))
                : request.header("Authorization", "Bearer " + token);
    }

    /** 웹은 쿠키와 Origin을 함께 보내고, 앱은 Origin 없이 Bearer만 보낸다. */
    private MockHttpServletRequestBuilder withTokenFromWeb(
            MockHttpServletRequestBuilder request, String token, boolean cookie) {
        return withToken(cookie ? request.header(HttpHeaders.ORIGIN, "http://localhost:3000") : request, token, cookie);
    }

    private void assertLoginRejected(String email, String password) throws Exception {
        mvc.perform(login(email, password)).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.message").value("이메일 또는 비밀번호가 올바르지 않습니다."))
                .andExpect(jsonPath("$.accessToken").doesNotExist())
                .andExpect(jsonPath("$.refreshToken").doesNotExist());
    }

    static Stream<Arguments> signupTransports() {
        return Stream.of(false, true).map(cookie -> Arguments.of(SIGNUP, cookie));
    }

    static Stream<Arguments> inactiveLoginRequesters() {
        return Stream.of("SUSPENDED", "DELETED", "MISSING", "REVOKED")
                .flatMap(accountStatus -> Stream.of(false, true).map(cookie -> Arguments.of(accountStatus, cookie)));
    }

    static Stream<Arguments> studentRequests() {
        return signupTransports().flatMap(arguments -> Stream.of(false, true)
                .map(verified -> Arguments.of(arguments.get()[0], verified, arguments.get()[1])));
    }

    static Stream<Arguments> revokedAdminRequests() {
        return Stream.of(
                Arguments.of(SIGNUP, User.Role.STUDENT, User.Status.ACTIVE),
                Arguments.of(SIGNUP, User.Role.ADMIN, User.Status.SUSPENDED),
                Arguments.of(SIGNUP, User.Role.ADMIN, User.Status.DELETED));
    }
}
