package com.giut.server.notification;

import com.giut.server.competition.entity.Competition;
import com.giut.server.competition.entity.CompetitionScrap;
import com.giut.server.competition.repository.CompetitionRepository;
import com.giut.server.competition.repository.CompetitionScrapRepository;
import com.giut.server.competition.service.CompetitionDeadlineNotifier;
import com.giut.server.notification.entity.Notification;
import com.giut.server.notification.repository.NotificationRepository;
import com.giut.server.team.dto.request.ApplyTeamRequest;
import com.giut.server.team.entity.Team;
import com.giut.server.team.entity.TeamMember;
import com.giut.server.team.entity.TeamRecruitment;
import com.giut.server.team.repository.TeamMemberRepository;
import com.giut.server.team.repository.TeamRecruitmentRepository;
import com.giut.server.team.repository.TeamRepository;
import com.giut.server.team.service.TeamService;
import com.giut.server.user.entity.User;
import com.giut.server.user.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.Limit;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:team_notification;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.flyway.enabled=false",
        "jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "DISCORD_ALERT_WEBHOOK_URL=", "DISCORD_SLOW_API_WEBHOOK_URL=",
        "app.ai-extraction.jobs.worker-enabled=false", "app.push.worker-enabled=false"
})
class TeamAndDeadlineNotificationPersistenceTest {
    @Autowired UserRepository users;
    @Autowired CompetitionRepository competitions;
    @Autowired CompetitionScrapRepository scraps;
    @Autowired TeamRepository teams;
    @Autowired TeamMemberRepository members;
    @Autowired TeamRecruitmentRepository recruitments;
    @Autowired TeamService service;
    @Autowired CompetitionDeadlineNotifier deadlineNotifier;
    @Autowired NotificationRepository notifications;
    @Autowired com.giut.server.notification.service.SystemNotificationService systemNotifications;
    @MockitoBean Clock clock;

    @Test
    void invitationAndApplicationEventsReachCorrectRecipients() {
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        when(clock.instant()).thenReturn(now);
        User leader = user();
        User applicant = user();
        User invitee = user();
        Competition competition = competition(leader, now.plusSeconds(86400));
        Team team = teams.saveAndFlush(Team.create(competition, leader, "테스트", null,
                Team.ActivityMode.ONLINE, (short) 5, (short) 1, Team.MeetingPlace.ANYWHERE));
        members.saveAndFlush(TeamMember.createLeader(team.getId(), leader.getId()));
        recruitments.saveAndFlush(TeamRecruitment.create(team.getId(), "BACKEND", (short) 3));

        var invitation = service.inviteUser(leader.getId(), team.getId(), invitee.getId(), "BACKEND", "안녕하세요");
        assertNotification(invitee.getId(), Notification.Type.TEAM_INVITED, team.getId(), "invitationId");
        service.rejectInvitation(invitee.getId(), team.getId(), invitation.applicationId());
        assertNotification(leader.getId(), Notification.Type.TEAM_INVITATION_REJECTED, team.getId(), "invitationId");

        var application = service.applyTeam(applicant.getId(), team.getId(),
                new ApplyTeamRequest("BACKEND", null, List.of(), null, null));
        assertNotification(leader.getId(), Notification.Type.TEAM_APPLICATION_RECEIVED, team.getId(), "applicationId");
        service.approveApplication(leader.getId(), team.getId(), application.applicationId(), "BACKEND");
        assertNotification(applicant.getId(), Notification.Type.TEAM_APPLICATION_ACCEPTED, team.getId(), "applicationId");

        User rejectedApplicant = user();
        var rejected = service.applyTeam(rejectedApplicant.getId(), team.getId(),
                new ApplyTeamRequest("BACKEND", null, List.of(), null, null));
        service.rejectApplication(leader.getId(), team.getId(), rejected.applicationId(), "이번에는 어렵습니다");
        assertNotification(rejectedApplicant.getId(), Notification.Type.TEAM_APPLICATION_REJECTED, team.getId(), "applicationId");

        User acceptedInvitee = user();
        var accepted = service.inviteUser(leader.getId(), team.getId(), acceptedInvitee.getId(), "BACKEND", null);
        service.acceptInvitation(acceptedInvitee.getId(), team.getId(), accepted.applicationId());
        assertNotification(leader.getId(), Notification.Type.TEAM_INVITATION_ACCEPTED, team.getId(), "invitationId");
        org.assertj.core.api.Assertions.assertThatThrownBy(
                () -> service.acceptInvitation(acceptedInvitee.getId(), team.getId(), accepted.applicationId()))
                .isInstanceOf(com.giut.server.global.exception.ResourceNotFoundException.class);
    }

    @Test
    void systemNoticesAreDeduplicatedForEachRecipient() {
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        when(clock.instant()).thenReturn(now);
        User recipient = user();
        assertThat(systemNotifications.send(List.of(recipient.getId()), "공지", "내용", "/notices", "notice-1")).isEqualTo(1);
        assertThat(systemNotifications.send(List.of(recipient.getId()), "공지", "내용", "/notices", "notice-1")).isZero();
        assertThat(notifications.findPage(recipient.getId(), null, Limit.of(10)))
                .filteredOn(n -> n.getNotificationType() == Notification.Type.SYSTEM).hasSize(1);
    }

    @Autowired com.giut.server.notification.service.NotificationService inbox;

    @Test
    void requestNotificationsShowTheCurrentStatusOfTheRequest() {
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        when(clock.instant()).thenReturn(now);
        User leader = user();
        User member = user();
        User canceling = user();
        Team team = teams.saveAndFlush(Team.create(competition(leader, now.plusSeconds(86400)), leader, "상태", null,
                Team.ActivityMode.ONLINE, (short) 5, (short) 1, Team.MeetingPlace.ANYWHERE));
        members.saveAndFlush(TeamMember.createLeader(team.getId(), leader.getId()));
        recruitments.saveAndFlush(TeamRecruitment.create(team.getId(), "BACKEND", (short) 3));

        var invitation = service.inviteUser(leader.getId(), team.getId(), member.getId(), "BACKEND", null);
        assertThat(statuses(member, Notification.Type.TEAM_INVITED)).containsExactly("PENDING");
        service.rejectInvitation(member.getId(), team.getId(), invitation.applicationId());
        assertThat(statuses(member, Notification.Type.TEAM_INVITED)).containsExactly("REJECTED");

        ApplyTeamRequest request = new ApplyTeamRequest("BACKEND", null, List.of(), null, null);
        var approved = service.applyTeam(member.getId(), team.getId(), request);
        var canceled = service.applyTeam(canceling.getId(), team.getId(), request);
        service.approveApplication(leader.getId(), team.getId(), approved.applicationId(), "BACKEND");
        service.cancelApplication(canceling.getId(), team.getId(), canceled.applicationId());
        assertThat(statuses(leader, Notification.Type.TEAM_APPLICATION_RECEIVED)).containsExactly("CANCELED", "APPROVED");
        // 버튼이 없는 결과 알림에는 넣지 않는다.
        assertThat(statuses(leader, Notification.Type.TEAM_INVITATION_REJECTED)).containsExactly("null");
    }

    private List<String> statuses(User user, Notification.Type type) {
        return inbox.list(user.getId(), null, null).notifications().stream()
                .filter(notification -> notification.type() == type)
                .map(notification -> String.valueOf(notification.payload().get("status"))).toList();
    }

    @Test
    void concurrentSystemNoticesCreateEachRecipientNotificationOnce() throws Exception {
        when(clock.instant()).thenReturn(Instant.parse("2026-01-01T00:00:00Z"));
        Long firstId = user().getId();
        Long secondId = user().getId();
        var start = new CyclicBarrier(2);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return systemNotifications.send(List.of(firstId, secondId), "공지", "내용", null, "concurrent");
            });
            var second = executor.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return systemNotifications.send(List.of(secondId, firstId), "공지", "내용", null, "concurrent");
            });
            assertThat(List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(2, 0);
        } finally {
            executor.shutdownNow();
        }
        for (Long recipient : List.of(firstId, secondId)) {
            assertThat(notifications.findPage(recipient, null, Limit.of(10)))
                    .filteredOn(n -> n.getNotificationType() == Notification.Type.SYSTEM).hasSize(1);
        }
    }

    @Test
    void deadlineNotificationsAreDeduplicatedAndExcludeClosedCompetitions() {
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        when(clock.instant()).thenReturn(now);
        User user = user();
        Competition due = competition(user, now.plusSeconds(48 * 3600));
        Competition expired = competition(user, now.minusSeconds(60));
        scraps.saveAllAndFlush(List.of(CompetitionScrap.create(user, due), CompetitionScrap.create(user, expired)));
        deadlineNotifier.notifyUpcomingDeadlines();
        deadlineNotifier.notifyUpcomingDeadlines();
        var list = notifications.findPage(user.getId(), null, Limit.of(20));
        assertThat(list).filteredOn(n -> n.getNotificationType() == Notification.Type.COMPETITION_DEADLINE_SOON)
                .hasSize(1).first().satisfies(n -> {
                    assertThat(n.getPayload()).contains("\"competitionId\":" + due.getId());
                    assertThat(n.getActionPath()).isEqualTo("/competitions/" + due.getId());
                });
    }

    private User user() {
        String id = UUID.randomUUID().toString();
        return users.saveAndFlush(User.createOAuthUser(id + "@example.com", "회원", User.OAuthProvider.KAKAO, id));
    }

    private Competition competition(User user, Instant deadline) {
        return competitions.saveAndFlush(Competition.create("공모전", Competition.Category.WEB_MOBILE_IT,
                "주최", "대학생", "소개", null, deadline, Competition.PublicationStatus.PUBLISHED,
                Competition.VerificationStatus.MANUALLY_VERIFIED, user));
    }

    private void assertNotification(Long userId, Notification.Type type, Long teamId, String idKey) {
        assertThat(notifications.findPage(userId, null, Limit.of(30))).filteredOn(n -> n.getNotificationType() == type)
                .hasSize(1).first().satisfies(n -> {
                    assertThat(n.getActionPath()).isEqualTo("/teams/" + teamId);
                    assertThat(n.getPayload()).contains("\"teamId\":" + teamId, "\"" + idKey + "\":");
                });
    }
}
