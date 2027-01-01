package com.giut.server.notification;

import com.giut.server.auth.security.JwtProvider;
import com.giut.server.notification.entity.Notification;
import com.giut.server.notification.entity.PushDevice;
import com.giut.server.notification.repository.NotificationRepository;
import com.giut.server.notification.repository.PushDeliveryRepository;
import com.giut.server.notification.repository.PushDeviceRepository;
import com.giut.server.user.entity.User;
import com.giut.server.user.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import com.giut.server.auth.entity.LoginSession;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 실제 Spring Security/JWT·MockMvc·H2(MySQL 모드)에서 알림함·기기 등록 API 계약을 commit된 상태로 검증한다. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:giut_notifications_api;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.flyway.enabled=false",
        "spring.jpa.show-sql=false", "jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "DISCORD_ALERT_WEBHOOK_URL=", "DISCORD_SLOW_API_WEBHOOK_URL=",
        "logging.level.org.hibernate.SQL=OFF", "logging.level.org.hibernate.orm.jdbc.bind=OFF",
        "app.ai-extraction.jobs.worker-enabled=false",
        "app.push.worker-enabled=false"
})
class NotificationApiPersistenceTest {
    private static final String NOTIFICATIONS = "/api/notifications";
    private static final String DEVICES = "/api/push-devices";

    @Autowired private WebApplicationContext context;
    @Autowired private JwtProvider jwt;
    @Autowired private UserRepository users;
    @Autowired private NotificationRepository notifications;
    @Autowired private PushDeviceRepository devices;
    @Autowired private PushDeliveryRepository deliveries;
    @Autowired private ObjectMapper objectMapper;

    private MockMvc mvc;
    private User member;
    private User other;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        member = verified("notify-member", "notify-member@uos.ac.kr");
        other = verified("notify-other", "notify-other@uos.ac.kr");
    }

    @AfterEach
    void cleanUp() {
        deliveries.deleteAll();
        devices.deleteAll();
        notifications.deleteAll();
        users.deleteAll();
    }

    @Test
    void onlyAdministratorsCanSendSystemNotices() throws Exception {
        User admin = users.saveAndFlush(User.createAdmin("notice-admin@example.com", "hash", "관리자"));

        mvc.perform(systemNotice("[" + member.getId() + "]", "notice-1", "/notices"))
                .andExpect(status().isUnauthorized());
        mvc.perform(as(systemNotice("[" + member.getId() + "]", "notice-1", "/notices"), member))
                .andExpect(status().isForbidden());
        assertThat(notifications.count()).isZero();

        mvc.perform(as(systemNotice("[" + member.getId() + "]", "notice-1", "/notices"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.createdCount").value(1));
        mvc.perform(as(get(NOTIFICATIONS), member))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.notifications[0].type").value("SYSTEM"));
    }

    @Test
    void rejectsInvalidSystemNoticeRequests() throws Exception {
        User admin = users.saveAndFlush(User.createAdmin("notice-admin@example.com", "hash", "관리자"));
        String recipientIds = "[" + member.getId() + "]";
        String tooManyRecipients = objectMapper.writeValueAsString(
                java.util.Collections.nCopies(501, member.getId()));

        for (var request : List.of(
                systemNotice(tooManyRecipients, "notice-1", "/notices"),
                systemNotice("[null]", "notice-1", "/notices"),
                systemNotice("[0]", "notice-1", "/notices"),
                systemNotice(recipientIds, "notice!", "/notices"),
                systemNotice(recipientIds, "notice-1", "//notices"))) {
            mvc.perform(as(request, admin)).andExpect(status().isBadRequest());
        }
        assertThat(notifications.count()).isZero();
    }

    private MockHttpServletRequestBuilder systemNotice(String userIds, String requestId, String actionPath) {
        String path = "/api/admin/notifications";
        return post(path).servletPath(path).contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"userIds":%s,"title":"공지","body":"내용","requestId":"%s","actionPath":"%s"}
                        """.formatted(userIds, requestId, actionPath));
    }

    @Test
    void listIsNewestFirstCursorPagedAndOnlyShowsOwnNotifications() throws Exception {
        List<Notification> mine = new ArrayList<>();
        for (int i = 1; i <= 5; i++) {
            mine.add(save(member, "알림 " + i, "{\"jobId\":" + i + "}"));
        }
        save(other, "다른 회원 알림", null);

        JsonNode first = body(mvc.perform(as(get(NOTIFICATIONS).param("size", "2"), member))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.notifications.length()").value(2))
                .andExpect(jsonPath("$.notifications[0].title").value("알림 5"))
                .andExpect(jsonPath("$.notifications[0].type").value("COMPETITION_EXTRACTION_SUBMITTED"))
                .andExpect(jsonPath("$.notifications[0].actionPath").value("/competitions/extractions/1"))
                .andExpect(jsonPath("$.notifications[0].payload.jobId").value(5))
                .andExpect(jsonPath("$.notifications[0].read").value(false))
                .andExpect(jsonPath("$.notifications[1].title").value("알림 4"))
                .andExpect(jsonPath("$.hasNext").value(true))
                .andReturn());
        long cursor = first.get("nextCursor").asLong();
        assertThat(cursor).isEqualTo(mine.get(3).getId());

        mvc.perform(as(get(NOTIFICATIONS).param("size", "2").param("cursor", Long.toString(cursor)), member))
                .andExpect(jsonPath("$.notifications[0].title").value("알림 3"))
                .andExpect(jsonPath("$.notifications[1].title").value("알림 2"))
                .andExpect(jsonPath("$.hasNext").value(true));
        mvc.perform(as(get(NOTIFICATIONS).param("size", "2").param("cursor", mine.get(1).getId().toString()), member))
                .andExpect(jsonPath("$.notifications.length()").value(1))
                .andExpect(jsonPath("$.notifications[0].title").value("알림 1"))
                .andExpect(jsonPath("$.notifications[0].payload.jobId").value(1))
                .andExpect(jsonPath("$.hasNext").value(false))
                .andExpect(jsonPath("$.nextCursor").doesNotExist());

        mvc.perform(as(get(NOTIFICATIONS).param("size", "51"), member)).andExpect(status().isBadRequest());
        mvc.perform(as(get(NOTIFICATIONS).param("size", "0"), member)).andExpect(status().isBadRequest());
        mvc.perform(as(get(NOTIFICATIONS).param("cursor", "abc"), member)).andExpect(status().isBadRequest());
        mvc.perform(get(NOTIFICATIONS)).andExpect(status().isUnauthorized());
    }

    @Test
    void readMarksOnlyOwnNotificationAndReadAllKeepsCountsConsistent() throws Exception {
        Notification first = save(member, "첫 알림", null);
        save(member, "둘째 알림", null);
        Notification othersNotification = save(other, "다른 회원 알림", null);

        mvc.perform(as(get(NOTIFICATIONS + "/unread-count"), member))
                .andExpect(status().isOk()).andExpect(jsonPath("$.count").value(2));

        mvc.perform(as(patch(NOTIFICATIONS + "/" + first.getId() + "/read"), member)).andExpect(status().isNoContent());
        Instant firstReadAt = notifications.findById(first.getId()).orElseThrow().getReadAt();
        assertThat(firstReadAt).isNotNull();
        // 다시 읽어도 처음 읽은 시각을 유지한다.
        mvc.perform(as(patch(NOTIFICATIONS + "/" + first.getId() + "/read"), member)).andExpect(status().isNoContent());
        assertThat(notifications.findById(first.getId()).orElseThrow().getReadAt()).isEqualTo(firstReadAt);

        // 다른 회원의 알림과 없는 알림은 같은 404다.
        mvc.perform(as(patch(NOTIFICATIONS + "/" + othersNotification.getId() + "/read"), member))
                .andExpect(status().isNotFound());
        mvc.perform(as(patch(NOTIFICATIONS + "/999999/read"), member)).andExpect(status().isNotFound());
        assertThat(notifications.findById(othersNotification.getId()).orElseThrow().getReadAt()).isNull();

        mvc.perform(as(get(NOTIFICATIONS + "/unread-count"), member)).andExpect(jsonPath("$.count").value(1));
        mvc.perform(as(patch(NOTIFICATIONS + "/read-all"), member))
                .andExpect(status().isOk()).andExpect(jsonPath("$.updatedCount").value(1));
        mvc.perform(as(get(NOTIFICATIONS + "/unread-count"), member)).andExpect(jsonPath("$.count").value(0));
        mvc.perform(as(get(NOTIFICATIONS + "/unread-count"), other)).andExpect(jsonPath("$.count").value(1));
    }

    @Test
    void deviceRegistrationUpsertsPerInstallationAndHandlesTokenAndAccountChanges() throws Exception {
        String installation = "install-0001";
        mvc.perform(json(put(DEVICES + "/" + installation), member,
                        "{\"pushToken\":\"ExponentPushToken[aaa]\",\"platform\":\"IOS\",\"appVersion\":\"1.0.0\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.installationId").value(installation))
                .andExpect(jsonPath("$.platform").value("IOS"))
                .andExpect(jsonPath("$.active").value(true));
        // 토큰이 바뀌면 같은 행을 갱신한다.
        mvc.perform(json(put(DEVICES + "/" + installation), member,
                        "{\"pushToken\":\"ExponentPushToken[bbb]\",\"platform\":\"IOS\"}"))
                .andExpect(status().isOk());
        assertThat(devices.findAll()).singleElement().satisfies(device -> {
            assertThat(device.getPushToken()).isEqualTo("ExponentPushToken[bbb]");
            assertThat(device.getUser().getId()).isEqualTo(member.getId());
            assertThat(device.getAppVersion()).isNull();
        });

        // 같은 폰에서 다른 계정으로 로그인하면 소유자가 바뀐다.
        mvc.perform(json(put(DEVICES + "/" + installation), other,
                        "{\"pushToken\":\"ExponentPushToken[bbb]\",\"platform\":\"IOS\"}"))
                .andExpect(status().isOk());
        assertThat(devices.findAll()).singleElement()
                .satisfies(device -> assertThat(device.getUser().getId()).isEqualTo(other.getId()));

        // 재설치로 설치 id가 바뀌었는데 토큰이 같으면 이전 설치 행을 비활성화한다(중복 발송 방지).
        mvc.perform(json(put(DEVICES + "/install-0002"), other,
                        "{\"pushToken\":\"ExponentPushToken[bbb]\",\"platform\":\"IOS\"}"))
                .andExpect(status().isOk());
        PushDevice old = devices.findAll().stream().filter(d -> d.getInstallationId().equals(installation)).findFirst().orElseThrow();
        assertThat(old.isActive()).isFalse();
        assertThat(old.getDeactivationReason()).isEqualTo(PushDevice.Reasons.TOKEN_REASSIGNED);

        // 다른 회원의 해제 요청은 영향이 없고, 본인 해제는 비활성화한다. 둘 다 204.
        mvc.perform(as(delete(DEVICES + "/install-0002"), member)).andExpect(status().isNoContent());
        assertThat(device("install-0002").isActive()).isTrue();
        mvc.perform(as(delete(DEVICES + "/install-0002"), other)).andExpect(status().isNoContent());
        assertThat(device("install-0002").isActive()).isFalse();
        assertThat(device("install-0002").getDeactivationReason()).isEqualTo(PushDevice.Reasons.LOGGED_OUT);
        // 다시 로그인해 등록하면 활성으로 돌아온다.
        mvc.perform(json(put(DEVICES + "/install-0002"), other,
                        "{\"pushToken\":\"ExponentPushToken[bbb]\",\"platform\":\"IOS\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.active").value(true));
        assertThat(device("install-0002").getDeactivationReason()).isNull();
    }

    @Test
    void deviceRegistrationRejectsInvalidInput() throws Exception {
        mvc.perform(json(put(DEVICES + "/install-0001"), member, "{\"pushToken\":\"fcm-raw-token\",\"platform\":\"IOS\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(json(put(DEVICES + "/install-0001"), member, "{\"pushToken\":\"ExponentPushToken[aaa]\",\"platform\":\"WEB\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(json(put(DEVICES + "/install-0001"), member, "{\"pushToken\":\"ExponentPushToken[aaa]\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(json(put(DEVICES + "/short"), member, "{\"pushToken\":\"ExponentPushToken[aaa]\",\"platform\":\"IOS\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(put(DEVICES + "/install-0001").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pushToken\":\"ExponentPushToken[aaa]\",\"platform\":\"IOS\"}"))
                .andExpect(status().isUnauthorized());
        assertThat(devices.count()).isZero();
        // 새 형식 토큰 이름(ExpoPushToken)도 허용한다.
        mvc.perform(json(put(DEVICES + "/install-0001"), member, "{\"pushToken\":\"ExpoPushToken[aaa]\",\"platform\":\"ANDROID\"}"))
                .andExpect(status().isOk());
    }

    @Autowired private com.giut.server.auth.repository.LoginSessionRepository sessions;

    @ParameterizedTest
    @ValueSource(strings = {"", "{\"installationId\":\"bad\"}"})
    void logoutAlwaysRevokesAllOwnedDevicesAndSessions(String body) throws Exception {
        Instant now = Instant.now();
        var firstSession = sessions.saveAndFlush(LoginSession.start(member, now, now.plusSeconds(3600)));
        var secondSession = sessions.saveAndFlush(LoginSession.start(member, now, now.plusSeconds(3600)));
        String firstAccess = jwt.generateAccessToken(member, firstSession.getId());
        String secondAccess = jwt.generateAccessToken(member, secondSession.getId());
        String secondRefresh = jwt.generateRefreshToken(member, secondSession);
        registerForLogout("install-logout", firstAccess);
        registerForLogout("install-second", secondAccess);
        registerForLogout("install-transferred", secondAccess);
        registerForLogout("install-legacy", jwt.generateAccessToken(member));
        registerForLogout("install-transferred", jwt.generateAccessToken(other));

        String path = "/api/auth/logout";
        var logout = post(path).servletPath(path).header("Authorization", "Bearer " + firstAccess);
        if (!body.isEmpty()) {
            logout.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        mvc.perform(logout).andExpect(status().isNoContent()).andExpect(header().exists("Set-Cookie"));

        assertThat(device("install-logout").isActive()).isFalse();
        assertThat(device("install-second").isActive()).isFalse();
        assertThat(device("install-legacy").isActive()).isFalse();
        assertThat(device("install-transferred").isActive()).isTrue();
        assertThat(device("install-transferred").getUser().getId()).isEqualTo(other.getId());
        assertThat(sessions.findAllById(List.of(firstSession.getId(), secondSession.getId()))).isEmpty();
        mvc.perform(refresh(secondRefresh)).andExpect(status().isUnauthorized());
        mvc.perform(get(NOTIFICATIONS).servletPath(NOTIFICATIONS).header("Authorization", "Bearer " + secondAccess))
                .andExpect(status().isForbidden());
    }

    private void registerForLogout(String installation, String access) throws Exception {
        String path = DEVICES + "/" + installation;
        mvc.perform(put(path).servletPath(path).header("Authorization", "Bearer " + access)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"pushToken":"ExpoPushToken[%s]","platform":"IOS"}
                        """.formatted(installation))).andExpect(status().isOk());
    }

    @Test
    void reusedRefreshTokenDisablesOnlyDevicesStillBoundToThatSession() throws Exception {
        Instant now = Instant.now();
        var session = sessions.saveAndFlush(com.giut.server.auth.entity.LoginSession.start(
                member, now, now.plusSeconds(3600)));
        String firstRefresh = jwt.generateRefreshToken(member, session);
        String access = jwt.generateAccessToken(member, session.getId());
        String payload = "{\"pushToken\":\"ExpoPushToken[one]\",\"platform\":\"IOS\"}";
        for (String installation : List.of("install-revoked", "install-transferred")) {
            mvc.perform(put(DEVICES + "/" + installation).servletPath(DEVICES + "/" + installation)
                    .header("Authorization", "Bearer " + access).contentType(MediaType.APPLICATION_JSON)
                    .content(payload.replace("[one]", "[" + installation + "]"))).andExpect(status().isOk());
            assertThat(device(installation).getLoginSessionId()).isEqualTo(session.getId());
        }
        mvc.perform(json(put(DEVICES + "/install-transferred"), other,
                payload.replace("[one]", "[install-transferred]"))).andExpect(status().isOk());

        String second = body(mvc.perform(refresh(firstRefresh)).andExpect(status().isOk()).andReturn())
                .get("refreshToken").asString();
        mvc.perform(refresh(second)).andExpect(status().isOk());
        mvc.perform(refresh(firstRefresh)).andExpect(status().isUnauthorized());

        assertThat(device("install-revoked").isActive()).isFalse();
        assertThat(device("install-transferred").isActive()).isTrue();
        assertThat(device("install-transferred").getUser().getId()).isEqualTo(other.getId());
    }

    @Test
    void withdrawalRemovesOnlyTheWithdrawnAccountsDevices() throws Exception {
        for (int i = 0; i < 2; i++) {
            mvc.perform(json(put(DEVICES + "/install-withdraw-" + i), member,
                    "{\"pushToken\":\"ExpoPushToken[withdraw-" + i + "]\",\"platform\":\"IOS\"}"))
                    .andExpect(status().isOk());
        }
        mvc.perform(json(put(DEVICES + "/install-remaining"), other,
                "{\"pushToken\":\"ExpoPushToken[remaining]\",\"platform\":\"IOS\"}"))
                .andExpect(status().isOk());

        mvc.perform(as(delete("/api/users/me"), member)).andExpect(status().isNoContent());

        assertThat(devices.findAll()).singleElement().satisfies(device -> {
            assertThat(device.getUser().getId()).isEqualTo(other.getId());
            assertThat(device.isActive()).isTrue();
        });
    }

    private MockHttpServletRequestBuilder refresh(String token) {
        return org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/auth/refresh")
                .servletPath("/api/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                .content("{\"refreshToken\":\"" + token + "\"}");
    }

    private PushDevice device(String installationId) {
        return devices.findAll().stream().filter(d -> d.getInstallationId().equals(installationId)).findFirst().orElseThrow();
    }

    private Notification save(User user, String title, String payload) {
        return notifications.saveAndFlush(Notification.create(user, Notification.Type.COMPETITION_EXTRACTION_SUBMITTED,
                title, "본문", "/competitions/extractions/1", payload, null, false, Instant.now()));
    }

    private JsonNode body(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    private User verified(String key, String universityEmail) {
        User user = User.createOAuthUser(key + "@example.com", key, User.OAuthProvider.KAKAO, key);
        user.verifyUniversityEmail(universityEmail);
        return users.saveAndFlush(user);
    }

    private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, User actor, String body) {
        return as(request, actor).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, User actor) {
        return request.header("Authorization", "Bearer " + jwt.generateAccessToken(actor)).with(servletRequest -> {
            servletRequest.setServletPath(servletRequest.getRequestURI());
            return servletRequest;
        });
    }
}
