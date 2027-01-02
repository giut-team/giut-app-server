package com.giut.server.user.service;

import com.giut.server.auth.dto.response.LoginResponse;
import com.giut.server.auth.repository.AppleRefreshTokenRepository;
import com.giut.server.auth.security.AppleJwtValidator;
import com.giut.server.auth.security.JwtProvider;
import com.giut.server.auth.service.AppleService;
import com.giut.server.auth.service.AppleTokenClient;
import com.giut.server.chat.dto.response.ChatMessageResponse;
import com.giut.server.chat.entity.*;
import com.giut.server.chat.event.ChatMessageBroadcaster;
import com.giut.server.chat.event.ChatMessageEvent;
import com.giut.server.chat.repository.*;
import com.giut.server.chat.security.ChatSubscriptionInterceptor;
import com.giut.server.competition.entity.Competition;
import com.giut.server.competition.entity.CompetitionScrap;
import com.giut.server.competition.repository.CompetitionRepository;
import com.giut.server.competition.repository.CompetitionScrapRepository;
import com.giut.server.global.exception.ConflictException;
import com.giut.server.notification.entity.Notification;
import com.giut.server.notification.entity.PushDevice;
import com.giut.server.notification.service.NotificationCommand;
import com.giut.server.notification.service.NotificationService;
import com.giut.server.profile.entity.ProfileRecommendation;
import com.giut.server.profile.entity.UserProfile;
import com.giut.server.profile.repository.ProfileRecommendationRepository;
import com.giut.server.profile.repository.ProfileShareLinkRepository;
import com.giut.server.profile.repository.UserProfileRepository;
import com.giut.server.profile.service.ProfileShareLinkService;
import com.giut.server.team.entity.Team;
import com.giut.server.team.entity.TeamApplication;
import com.giut.server.team.entity.TeamMember;
import com.giut.server.team.repository.TeamApplicationRepository;
import com.giut.server.team.repository.TeamMemberRepository;
import com.giut.server.team.repository.TeamRepository;
import com.giut.server.user.entity.User;
import com.giut.server.user.repository.UserRepository;
import com.giut.server.user.support.PersonalDataFixture;
import jakarta.persistence.EntityManager;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Real security/MVC/service commits in a class-specific H2 DB. No shared DB or external OAuth calls. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:giut_withdrawal;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=5000",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.flyway.enabled=false",
        "spring.jpa.show-sql=false", "jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "jwt.expiration-time=3600000", "jwt.refresh-expiration-time=1209600000",
        "DISCORD_ALERT_WEBHOOK_URL=", "DISCORD_SLOW_API_WEBHOOK_URL=",
        "DISCORD_PROFILE_REPORT_WEBHOOK_URL=", "DISCORD_SLOW_API_ENABLED=false",
        "DISCORD_PROFILE_REPORT_ENABLED=false", "app.oauth.cookie-secure=true",
        "apple.token-encryption-key=dGVzdC1vbmx5LWFwcGxlLXRva2VuLWtleS0zMi1ieXQ=",
        "app.push.worker-enabled=false",
        "logging.level.org.hibernate.SQL=OFF", "logging.level.org.hibernate.orm.jdbc.bind=OFF"
})
class UserWithdrawalPersistenceTest {
    private static final String PATH = "/api/users/me";
    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository users;
    @Autowired private UserProfileRepository profiles;
    @Autowired private ProfileShareLinkRepository links;
    @Autowired private ProfileShareLinkService sharing;
    @Autowired private CompetitionRepository competitions;
    @Autowired private TeamRepository teams;
    @Autowired private TeamMemberRepository teamMembers;
    @Autowired private ChatRoomRepository rooms;
    @Autowired private ChatRoomMemberRepository roomMembers;
    @Autowired private ChatMessageRepository messages;
    @Autowired private ChatMessageBroadcaster broadcaster;
    @Autowired private ChatSubscriptionInterceptor subscriptions;
    @Autowired private JwtProvider jwt;
    @Autowired private UserWithdrawalService service;
    @Autowired private PlatformTransactionManager transactions;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private AppleService apple;
    @Autowired private AppleRefreshTokenRepository appleRefreshTokens;
    @Autowired private TeamApplicationRepository applications;
    @Autowired private ProfileRecommendationRepository recommendations;
    @Autowired private CompetitionScrapRepository scraps;
    @Autowired private NotificationService notifications;
    @Autowired private EntityManager em;
    @MockitoBean private AppleJwtValidator appleValidator;
    @MockitoBean private AppleTokenClient appleTokens;
    @MockitoBean private SimpMessagingTemplate messaging;
    private MockMvc mvc;
    private PersonalDataFixture personalData;
    private User target;
    private User viewer;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        jdbc.execute("CREATE ALIAS IF NOT EXISTS JSON_QUOTE FOR 'com.giut.server.profile.support.H2ProfileJsonFunctions.jsonQuote'");
        jdbc.execute("CREATE ALIAS IF NOT EXISTS JSON_CONTAINS FOR 'com.giut.server.profile.support.H2ProfileJsonFunctions.jsonContains'");
        personalData = new PersonalDataFixture(em, new TransactionTemplate(transactions), jdbc);
        target = student("target");
        viewer = student("viewer");
    }

    @AfterEach
    void cleanUp() {
        messages.deleteAll(); roomMembers.deleteAll(); rooms.deleteAll();
        applications.deleteAll(); recommendations.deleteAll(); scraps.deleteAll();
        teamMembers.deleteAll(); teams.deleteAll(); competitions.deleteAll();
        personalData.deleteAll(); appleRefreshTokens.deleteAll(); users.deleteAll();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void withdrawsSelfWithOrWithoutSchoolVerificationAndErasesPersonalInfo(boolean verified) throws Exception {
        if (!verified) { target.revokeUniversityVerification(); target = users.saveAndFlush(target); }
        LocalDateTime before = target.getUpdatedAt();
        String token = jwt.generateAccessToken(target);
        MockHttpServletRequestBuilder request = delete(PATH).param("userId", viewer.getId().toString());
        if (verified) request.header(HttpHeaders.ORIGIN, "http://localhost:3000").cookie(new Cookie("giut_access_token", token));
        else request.header("Authorization", "Bearer " + token);
        var result = mvc.perform(path(request)).andExpect(status().isNoContent())
                .andExpect(content().string(""))
                .andExpect(header().string("Cache-Control", "no-store")).andReturn();
        assertThat(result.getResponse().getHeaders(HttpHeaders.SET_COOKIE)).hasSize(2).allSatisfy(cookie ->
                assertThat(cookie).contains("Max-Age=0", "Path=/", "HttpOnly", "Secure", "SameSite=None"));
        assertThat(result.getResponse().getHeaders(HttpHeaders.SET_COOKIE))
                .anySatisfy(cookie -> assertThat(cookie).startsWith("giut_access_token="))
                .anySatisfy(cookie -> assertThat(cookie).startsWith("giut_refresh_token="));

        User stored = users.findById(target.getId()).orElseThrow();
        assertThat(stored.getStatus()).isEqualTo(User.Status.DELETED);
        assertThat(stored.getUpdatedAt()).isAfterOrEqualTo(before);
        assertThat(stored.getEmail()).isEqualTo("withdrawn-" + target.getId());
        assertThat(stored.getNickname()).isEqualTo("탈퇴한 회원");
        assertThat(stored.getOauthProviderId()).isNull();
        assertThat(stored.getUniversityEmailHash()).isNull();
        assertThat(stored.getUniversityVerifiedAt()).isNull();
        assertThat(stored.getCreatedAt()).isEqualTo(target.getCreatedAt());
        assertThat(profiles.findById(target.getId()).orElseThrow().getBio()).isNull();
        assertThat(users.findById(viewer.getId()).orElseThrow().getStatus()).isEqualTo(User.Status.ACTIVE);
        assertThat(users.count()).isEqualTo(2);
    }

    @Test
    void erasesEveryKindOfOwnPersonalDataAndKeepsOtherMembersAndSharedRecords() throws Exception {
        Team team = team(viewer);
        personalData.save(target.getId(), viewer.getId());
        personalData.save(viewer.getId(), target.getId());
        TeamApplication application = applications.saveAndFlush(
                TeamApplication.create(team.getId(), target.getId(), "BACKEND", "지원합니다"));
        ProfileRecommendation recommendation = recommendations.saveAndFlush(ProfileRecommendation.create(target, viewer));
        CompetitionScrap scrap = scraps.saveAndFlush(CompetitionScrap.create(target, competitions.findAll().getFirst()));
        assertThat(personalData.ownedRows(target.getId())).allSatisfy((table, rows) -> assertThat(rows).as(table).hasSize(1));
        var viewerData = personalData.ownedRows(viewer.getId());
        var viewerRows = personalData.memberRows(viewer.getId());

        mvc.perform(as(target, delete(PATH))).andExpect(status().isNoContent());

        assertThat(personalData.ownedRows(target.getId())).allSatisfy((table, rows) -> assertThat(rows).as(table).isEmpty());
        assertThat(users.findById(target.getId()).orElseThrow().getStudentNo()).isNull();
        assertThat(profiles.findById(target.getId()).orElseThrow()).satisfies(profile -> {
            assertThat(profile.getDepartment()).isEqualTo(UserProfile.DepartmentType.COMPUTER_SCIENCE);
            assertThat(profile.getActivityStatus()).isEqualTo(UserProfile.ActivityStatus.RESTING);
            assertThat(profile.isSearchable()).isFalse();
            assertThat(profile).extracting("grade", "gender", "profileImageUrl", "bio").containsOnlyNulls();
        });
        assertThat(personalData.reportOf(target.getId()))
                .containsEntry("snapshot_nickname", "탈퇴한 회원").containsEntry("snapshot_bio", null)
                .containsEntry("snapshot_profile_image_url", null)
                .containsEntry("reason", "OTHER").containsEntry("description", "신고 설명");
        assertThat(personalData.ownedRows(viewer.getId())).isEqualTo(viewerData);
        assertThat(personalData.memberRows(viewer.getId())).isEqualTo(viewerRows);
        assertThat(applications.findById(application.getId()).orElseThrow().getMessage()).isEqualTo("지원합니다");
        assertThat(recommendations.existsById(recommendation.getId())).isTrue();
        assertThat(scraps.existsById(scrap.getId())).isTrue();
    }

    @Test
    void erasesOnlyTheChatPushesSentByTheWithdrawnMember() throws Exception {
        String sentByTarget = Notification.chatMessageKeyPrefix(target.getId()) + "1:" + viewer.getId();
        // 1번 회원이 탈퇴할 때 12번 회원처럼 번호의 앞자리만 같은 회원이 보낸 푸시는 남아야 한다.
        String sentByOther = Notification.chatMessageKeyPrefix(Long.valueOf(target.getId() + "2")) + "2:" + viewer.getId();
        String otherKind = "team-invited:" + target.getId() + ":" + viewer.getId();
        Instant now = Instant.now();
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            em.persist(PushDevice.register(em.find(User.class, viewer.getId()), "install-viewer", "token-viewer",
                    PushDevice.Platform.IOS, null, now));
            notifications.createAll(List.of(
                    notificationToViewer(Notification.Type.CHAT_MESSAGE, sentByTarget, true),
                    notificationToViewer(Notification.Type.CHAT_MESSAGE, sentByOther, true),
                    notificationToViewer(Notification.Type.TEAM_INVITED, otherKind, false)), now);
        });
        assertThat(pushedDedupKeys()).containsExactlyInAnyOrder(sentByTarget, sentByOther, otherKind);

        mvc.perform(as(target, delete(PATH))).andExpect(status().isNoContent());

        assertThat(jdbc.queryForList("select dedup_key from notifications", String.class))
                .containsExactlyInAnyOrder(sentByOther, otherKind);
        assertThat(pushedDedupKeys()).containsExactlyInAnyOrder(sentByOther, otherKind);
    }

    private NotificationCommand notificationToViewer(Notification.Type type, String dedupKey, boolean pushOnly) {
        return new NotificationCommand(viewer.getId(), type, "제목", "본문", null, null, dedupKey, pushOnly);
    }

    /** 발송 기록마다 그 알림의 dedupKey. */
    private List<String> pushedDedupKeys() {
        return jdbc.queryForList("select n.dedup_key from push_deliveries d left join notifications n on n.id = d.notification_id",
                String.class);
    }

    @Test
    void oldBearerAndCookieCannotReachProtectedApisAndRepeatedWithdrawalDoesNotWriteAgain() throws Exception {
        String token = jwt.generateAccessToken(target);
        mvc.perform(as(target, delete(PATH))).andExpect(status().isNoContent());
        LocalDateTime deletedAt = users.findById(target.getId()).orElseThrow().getUpdatedAt();
        // 공유 카드도 로그인이 필요한 API라 탈퇴한 토큰이면 다른 보호 API처럼 403이다.
        for (String route : new String[]{"/api/userprofile/me/profile", "/api/competitions",
                "/api/members/university-email/status", "/api/chat-rooms", "/api/profile/shares/any-token"}) {
            mvc.perform(path(get(route)).header("Authorization", "Bearer " + token))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(403));
            mvc.perform(path(get(route)).cookie(new Cookie("giut_access_token", token)))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(path(delete(PATH)).header("Authorization", "Bearer " + token)).andExpect(status().isForbidden());
        assertThat(users.findById(target.getId()).orElseThrow().getUpdatedAt()).isEqualTo(deletedAt);
        mvc.perform(path(get("/actuator/health"))).andExpect(status().isOk());
    }

    @Test
    void anonymousInvalidAndRefreshTokensCannotWithdraw() throws Exception {
        mvc.perform(path(delete(PATH))).andExpect(status().isUnauthorized());
        mvc.perform(path(delete(PATH)).header("Authorization", "Bearer invalid")).andExpect(status().isUnauthorized());
        mvc.perform(path(delete(PATH)).header("Authorization", "Bearer " + jwt.generateRefreshToken(target)))
                .andExpect(status().isUnauthorized());
        assertThat(users.findById(target.getId()).orElseThrow().getStatus()).isEqualTo(User.Status.ACTIVE);
    }

    @Test
    void administratorCannotWithdrawEvenWhenNoTeamsExist() throws Exception {
        User admin = users.saveAndFlush(User.createAdmin("admin@example.com", "hash", "관리자"));
        mvc.perform(as(admin, delete(PATH))).andExpect(status().isForbidden())
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));
        assertThat(users.findById(admin.getId()).orElseThrow().getStatus()).isEqualTo(User.Status.ACTIVE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"RECRUITING", "CLOSED", "ARCHIVED"})
    void soloLeaderWithdrawalArchivesTeam(String status) throws Exception {
        Team team = team(target);
        ReflectionTestUtils.setField(team, "status", Team.Status.valueOf(status));
        teams.saveAndFlush(team);
        mvc.perform(as(target, delete(PATH))).andExpect(status().isNoContent());
        assertThat(teams.findById(team.getId()).orElseThrow().getStatus()).isEqualTo(Team.Status.ARCHIVED);
        assertThat(users.findById(target.getId()).orElseThrow().getStatus()).isEqualTo(User.Status.DELETED);
    }

    @Test
    void withdrawalTransfersLeadershipAndRemovesMemberFromActiveCount() throws Exception {
        Team team = team(target);
        TeamMember leader = teamMembers.saveAndFlush(TeamMember.createLeader(team.getId(), target.getId()));
        TeamMember successor = teamMembers.saveAndFlush(TeamMember.createMember(team.getId(), viewer.getId(), "BACKEND"));
        mvc.perform(as(target, delete(PATH))).andExpect(status().isNoContent());
        assertThat(teams.findById(team.getId()).orElseThrow().getLeader().getId()).isEqualTo(viewer.getId());
        assertThat(teamMembers.findById(leader.getId()).orElseThrow().getStatus()).isEqualTo(TeamMember.Status.LEFT);
        assertThat(teamMembers.findById(successor.getId()).orElseThrow().getRole()).isEqualTo(TeamMember.Role.LEADER);
        assertThat(teamMembers.countByTeamIdAndStatus(team.getId(), TeamMember.Status.ACTIVE)).isEqualTo(1);
        assertThat(notificationTypesOf(viewer)).containsExactly("TEAM_LEADER_TRANSFERRED");
    }

    @Test
    void withdrawingConfirmedTeamMemberLeavesTheTeamAndKeepsConfirmation() throws Exception {
        Team team = team(viewer);
        team.confirmParticipation(Instant.parse("2026-01-01T00:00:00Z"));
        teams.saveAndFlush(team);
        teamMembers.saveAndFlush(TeamMember.createLeader(team.getId(), viewer.getId()));
        TeamMember member = teamMembers.saveAndFlush(
                TeamMember.createMember(team.getId(), target.getId(), "BACKEND"));

        mvc.perform(as(target, delete(PATH))).andExpect(status().isNoContent());

        assertThat(teamMembers.findById(member.getId()).orElseThrow().getStatus())
                .isEqualTo(TeamMember.Status.LEFT);
        assertThat(teamMembers.countByTeamIdAndStatus(team.getId(), TeamMember.Status.ACTIVE)).isEqualTo(1);
        assertThat(teams.findById(team.getId()).orElseThrow().getParticipationConfirmedAt())
                .isEqualTo(Instant.parse("2026-01-01T00:00:00Z"));
    }

    @Test
    void withdrawalCancelsOwnPendingApplicationsAndInvitationsButKeepsDecidedHistory() throws Exception {
        Team team = team(viewer);
        TeamApplication pending = applications.saveAndFlush(TeamApplication.create(team.getId(), target.getId(), "BACKEND", null));
        TeamApplication invitation = applications.saveAndFlush(TeamApplication.createInvitation(team.getId(), target.getId(), "BACKEND", null));
        TeamApplication decided = TeamApplication.create(team.getId(), target.getId(), "BACKEND", null);
        decided.reject("완료");
        decided = applications.saveAndFlush(decided);
        mvc.perform(as(target, delete(PATH))).andExpect(status().isNoContent());
        assertThat(applications.findById(pending.getId()).orElseThrow().getStatus()).isEqualTo(TeamApplication.Status.CANCELED);
        assertThat(applications.findById(invitation.getId()).orElseThrow().getStatus()).isEqualTo(TeamApplication.Status.CANCELED);
        assertThat(applications.findById(decided.getId()).orElseThrow().getStatus()).isEqualTo(TeamApplication.Status.REJECTED);
    }

    @Test
    void archivesSoloTeamAndCancelsItsPendingApplications() throws Exception {
        Team team = team(target);
        TeamApplication pending = applications.saveAndFlush(TeamApplication.create(team.getId(), viewer.getId(), "BACKEND", null));
        TeamApplication invitation = applications.saveAndFlush(TeamApplication.createInvitation(team.getId(), viewer.getId(), "BACKEND", null));
        mvc.perform(as(target, delete(PATH))).andExpect(status().isNoContent());
        assertThat(notificationTypesOf(viewer)).containsOnly("TEAM_RECRUITMENT_ENDED");
        assertThat(teams.findById(team.getId()).orElseThrow().getStatus()).isEqualTo(Team.Status.ARCHIVED);
        assertThat(applications.findById(pending.getId()).orElseThrow().getStatus()).isEqualTo(TeamApplication.Status.CANCELED);
        assertThat(applications.findById(invitation.getId()).orElseThrow().getStatus()).isEqualTo(TeamApplication.Status.CANCELED);
    }

    private java.util.List<String> notificationTypesOf(User user) {
        return jdbc.queryForList("select notification_type from notifications where user_id = ?", String.class, user.getId());
    }

    @Test
    void skipsCandidateLeadingAnotherRecruitingTeam() throws Exception {
        Competition competition = competition();
        Team team = teams.saveAndFlush(newTeam(competition, target));
        teams.saveAndFlush(newTeam(competition, viewer));
        User next = student("next-leader");
        teamMembers.saveAndFlush(TeamMember.createMember(team.getId(), viewer.getId(), "BACKEND"));
        teamMembers.saveAndFlush(TeamMember.createMember(team.getId(), next.getId(), "BACKEND"));
        mvc.perform(as(target, delete(PATH))).andExpect(status().isNoContent());
        assertThat(teams.findById(team.getId()).orElseThrow().getLeader().getId()).isEqualTo(next.getId());
    }

    @Test
    void closesExpiredRecruitmentAndTransfersToAnExistingLeader() throws Exception {
        Instant cutoff = Instant.parse("2020-01-02T00:00:00Z");
        Competition competition = competitions.saveAndFlush(Competition.create("마감된 공모전",
                Competition.Category.WEB_MOBILE_IT, null, null, "소개", cutoff.minusSeconds(86400), cutoff,
                Competition.PublicationStatus.PUBLISHED, Competition.VerificationStatus.MANUALLY_VERIFIED, null));
        Team team = teams.saveAndFlush(newTeam(competition, target));
        Team otherTeam = teams.saveAndFlush(newTeam(competition, viewer));
        TeamMember outgoing = teamMembers.saveAndFlush(TeamMember.createLeader(team.getId(), target.getId()));
        TeamMember successor = teamMembers.saveAndFlush(TeamMember.createMember(team.getId(), viewer.getId(), "BACKEND"));

        mvc.perform(as(target, delete(PATH))).andExpect(status().isNoContent());

        Team transferred = teams.findById(team.getId()).orElseThrow();
        assertThat(transferred.getStatus()).isEqualTo(Team.Status.CLOSED);
        assertThat(transferred.getLeader().getId()).isEqualTo(viewer.getId());
        assertThat(teams.findById(otherTeam.getId()).orElseThrow().getStatus()).isEqualTo(Team.Status.RECRUITING);
        assertThat(teamMembers.findById(outgoing.getId()).orElseThrow().getStatus()).isEqualTo(TeamMember.Status.LEFT);
        assertThat(teamMembers.findById(successor.getId()).orElseThrow().getRole()).isEqualTo(TeamMember.Role.LEADER);
        assertThat(users.findById(target.getId()).orElseThrow().getStatus()).isEqualTo(User.Status.DELETED);
    }

    @Test
    void conflictOnLaterTeamRollsBackEarlierTransfersAndPendingRecords() throws Exception {
        Competition firstCompetition = competition();
        Competition secondCompetition = competition();
        Team first = teams.saveAndFlush(newTeam(firstCompetition, target));
        Team second = teams.saveAndFlush(newTeam(secondCompetition, target));
        teams.saveAndFlush(newTeam(secondCompetition, viewer));
        TeamMember firstMember = teamMembers.saveAndFlush(TeamMember.createMember(first.getId(), viewer.getId(), "BACKEND"));
        teamMembers.saveAndFlush(TeamMember.createMember(second.getId(), viewer.getId(), "BACKEND"));
        TeamApplication pending = applications.saveAndFlush(TeamApplication.create(first.getId(), target.getId(), "BACKEND", null));
        mvc.perform(as(target, delete(PATH))).andExpect(status().isConflict());
        assertThat(users.findById(target.getId()).orElseThrow().getStatus()).isEqualTo(User.Status.ACTIVE);
        assertThat(teams.findById(first.getId()).orElseThrow().getLeader().getId()).isEqualTo(target.getId());
        assertThat(teamMembers.findById(firstMember.getId()).orElseThrow().getRole()).isEqualTo(TeamMember.Role.MEMBER);
        assertThat(applications.findById(pending.getId()).orElseThrow().getStatus()).isEqualTo(TeamApplication.Status.PENDING);
    }

    @Test
    void withdrawnProfileDisappearsFromPublicListDetailAndPreviouslyIssuedShares() throws Exception {
        String share = "/api/profile/shares/" + sharing.createLink(target.getId()).token();
        mvc.perform(as(viewer, get("/api/profile"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1));
        // 공유 카드는 로그인이 필요하다.
        mvc.perform(path(get(share))).andExpect(status().isUnauthorized());
        mvc.perform(as(viewer, get(share))).andExpect(status().isOk());
        mvc.perform(as(target, delete(PATH))).andExpect(status().isNoContent());
        mvc.perform(as(viewer, get("/api/profile"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0)).andExpect(jsonPath("$.profiles").isEmpty());
        mvc.perform(as(viewer, get("/api/profile/" + target.getId()))).andExpect(status().isNotFound());
        mvc.perform(as(viewer, get(share))).andExpect(status().isNotFound());
        mvc.perform(as(viewer, get(share + "/target"))).andExpect(status().isNotFound());
        assertThat(profiles.existsById(target.getId())).isTrue();
        assertThat(links.count()).isZero();
    }

    @Test
    void memberHistoryAndChatRecordsRemainButAccountCannotSubscribeOrReceiveNewMessages() throws Exception {
        Team team = team(viewer);
        TeamMember membership = teamMembers.saveAndFlush(TeamMember.createMember(team.getId(), target.getId(), "BACKEND"));
        ChatRoom room = rooms.saveAndFlush(ChatRoom.createPersonalRoom(target.getId(), viewer.getId()));
        roomMembers.saveAndFlush(ChatRoomMember.join(room.getId(), target.getId()));
        roomMembers.saveAndFlush(ChatRoomMember.join(room.getId(), viewer.getId()));
        ChatMessage message = messages.saveAndFlush(ChatMessage.createText(room.getId(), viewer.getId(), "보존할 메시지"));
        var connect = StompHeaderAccessor.create(StompCommand.CONNECT);
        connect.setUser(() -> target.getId().toString());
        var frame = MessageBuilder.createMessage(new byte[0], connect.getMessageHeaders());
        assertThatCode(() -> subscriptions.preSend(frame, null)).doesNotThrowAnyException();
        mvc.perform(as(target, delete(PATH))).andExpect(status().isNoContent());

        assertThatThrownBy(() -> subscriptions.preSend(frame, null)).isInstanceOf(AccessDeniedException.class);
        ChatMessageResponse response = ChatMessageResponse.from(message);
        broadcaster.broadcast(new ChatMessageEvent(response));
        verify(messaging).convertAndSendToUser(viewer.getId().toString(), "/queue/chat-rooms/" + room.getId(), response);
        verify(messaging, never()).convertAndSendToUser(target.getId().toString(), "/queue/chat-rooms/" + room.getId(), response);
        assertThat(teamMembers.findById(membership.getId()).orElseThrow().getStatus()).isEqualTo(TeamMember.Status.LEFT);
        assertThat(roomMembers.findByChatRoomIdAndUserId(room.getId(), target.getId()).orElseThrow().getLeftAt()).isNull();
        assertThat(messages.findById(message.getId()).orElseThrow().getContent()).isEqualTo("보존할 메시지");
    }

    @Test
    void accountWithoutProfileCanAlsoWithdraw() throws Exception {
        profiles.deleteById(target.getId());
        mvc.perform(as(target, delete(PATH))).andExpect(status().isNoContent());
        assertThat(users.findById(target.getId()).orElseThrow().getStatus()).isEqualTo(User.Status.DELETED);
    }

    @Test
    void socialLoginAfterWithdrawalJoinsAsNewMemberWithoutRestoringTheOldAccount() throws Exception {
        ReflectionTestUtils.setField(target, "oauthProvider", User.OAuthProvider.APPLE);
        ReflectionTestUtils.setField(target, "appleId", target.getOauthProviderId()); users.saveAndFlush(target);
        mvc.perform(as(target, delete(PATH))).andExpect(status().isNoContent());
        Map<String, Object> claims = Map.of("sub", target.getOauthProviderId(), "email", target.getEmail());
        when(appleValidator.validateAndGetClaims(eq("callback-token"), any(), eq("nonce"))).thenReturn(claims);
        when(appleTokens.exchangeAuthorizationCode(eq("code"), any(), any())).thenReturn(new AppleTokenClient.AppleTokenResponse("exchange-token", "refresh-token"));
        when(appleValidator.validateAndGetClaims(eq("exchange-token"), any())).thenReturn(claims);
        when(appleValidator.extractAppleUserId(claims)).thenReturn(target.getOauthProviderId());
        when(appleValidator.extractEmail(claims)).thenReturn(target.getEmail());
        LoginResponse joined = apple.loginWithApple("code", "callback-token", "이름", "nonce");
        assertThat(users.count()).isEqualTo(3);
        assertThat(users.findById(joined.getId()).orElseThrow().getStatus()).isEqualTo(User.Status.ACTIVE);
        User withdrawn = users.findById(target.getId()).orElseThrow();
        assertThat(withdrawn.getStatus()).isEqualTo(User.Status.DELETED);
        assertThat(withdrawn.getAppleId()).as("저장된 토큰이 없으면 탈퇴할 때 지운다").isNull();
    }

    @Test
    void withdrawalWaitsForTheUserLockAndSeesAConcurrentlyCreatedTeam() throws Exception {
        Competition competition = competition();
        var locked = new CountDownLatch(1); var release = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var creation = executor.submit(() -> new TransactionTemplate(transactions).execute(status -> {
                User leader = users.findByIdForUpdate(target.getId()).orElseThrow();
                locked.countDown();
                try { if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("lock test timed out"); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IllegalStateException(e); }
                return teams.saveAndFlush(newTeam(competition, leader)).getId();
            }));
            assertThat(locked.await(5, TimeUnit.SECONDS)).isTrue();
            var withdrawal = executor.submit(() -> service.withdraw(target.getId()));
            assertThatThrownBy(() -> withdrawal.get(200, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
            release.countDown(); creation.get(5, TimeUnit.SECONDS);
            withdrawal.get(5, TimeUnit.SECONDS);
            assertThat(users.findById(target.getId()).orElseThrow().getStatus()).isEqualTo(User.Status.DELETED);
            assertThat(teams.findAllByLeader_Id(target.getId()).getFirst().getStatus()).isEqualTo(Team.Status.ARCHIVED);
        } finally { release.countDown(); executor.shutdownNow(); executor.awaitTermination(5, TimeUnit.SECONDS); }
    }

    private User student(String name) {
        User user = User.createOAuthUser(name + "@example.com", name, User.OAuthProvider.KAKAO, "withdraw-" + name);
        user.verifyUniversityEmail(name + "@uos.ac.kr");
        user = users.saveAndFlush(user);
        profiles.saveAndFlush(UserProfile.create(user, UserProfile.DepartmentType.COMPUTER_SCIENCE,
                UserProfile.ActivityStatus.LOOKING_FOR_TEAM, (short) 3, null, null, "보존할 소개", true, "[\"DEVELOPMENT\"]"));
        jdbc.update("UPDATE user_profiles SET primary_roles = JSON '[\"DEVELOPMENT\"]' WHERE user_id = ?", user.getId());
        return users.findById(user.getId()).orElseThrow();
    }

    private Competition competition() {
        return competitions.saveAndFlush(Competition.create("탈퇴 검증 공모전", Competition.Category.WEB_MOBILE_IT,
                null, null, "소개", Instant.now(), Instant.now().plusSeconds(86400),
                Competition.PublicationStatus.PUBLISHED, Competition.VerificationStatus.MANUALLY_VERIFIED, null));
    }
    private Team team(User leader) { return teams.saveAndFlush(newTeam(competition(), leader)); }
    private Team newTeam(Competition competition, User leader) {
        return Team.create(competition, leader, "기존 팀", "소개", Team.ActivityMode.ONLINE,
                (short) 5, (short) 1, Team.MeetingPlace.ANYWHERE);
    }
    private MockHttpServletRequestBuilder as(User user, MockHttpServletRequestBuilder request) {
        return path(request).header("Authorization", "Bearer " + jwt.generateAccessToken(user));
    }
    private MockHttpServletRequestBuilder path(MockHttpServletRequestBuilder request) {
        return request.with(servlet -> { servlet.setServletPath(servlet.getRequestURI()); return servlet; });
    }
}
