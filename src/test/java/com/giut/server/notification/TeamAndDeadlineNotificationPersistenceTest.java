package com.giut.server.notification;

import com.giut.server.competition.entity.Competition;
import com.giut.server.competition.entity.CompetitionScrap;
import com.giut.server.competition.repository.CompetitionRepository;
import com.giut.server.competition.repository.CompetitionScrapRepository;
import com.giut.server.competition.service.CompetitionDeadlineNotifier;
import com.giut.server.notification.entity.Notification;
import com.giut.server.notification.repository.NotificationRepository;
import com.giut.server.notification.service.NotificationService;
import com.giut.server.team.dto.request.ApplyTeamRequest;
import com.giut.server.team.entity.Team;
import com.giut.server.team.entity.TeamApplication;
import com.giut.server.team.entity.TeamMember;
import com.giut.server.team.entity.TeamRecruitment;
import com.giut.server.team.repository.TeamApplicationRepository;
import com.giut.server.team.repository.TeamMemberRepository;
import com.giut.server.team.repository.TeamRecruitmentRepository;
import com.giut.server.team.repository.TeamRepository;
import com.giut.server.team.service.TeamDeadlineNotifier;
import com.giut.server.team.service.TeamService;
import com.giut.server.user.entity.User;
import com.giut.server.user.entity.UserBlock;
import com.giut.server.user.repository.UserBlockRepository;
import com.giut.server.user.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.Limit;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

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
        "app.team-invite.frontend-base-url=https://example.com",
        "app.ai-extraction.jobs.worker-enabled=false", "app.push.worker-enabled=false"
})
class TeamAndDeadlineNotificationPersistenceTest {
    @Autowired UserRepository users;
    @Autowired CompetitionRepository competitions;
    @Autowired CompetitionScrapRepository scraps;
    @Autowired TeamRepository teams;
    @Autowired TeamMemberRepository members;
    @Autowired TeamRecruitmentRepository recruitments;
    @Autowired TeamApplicationRepository applications;
    @Autowired UserBlockRepository blocks;
    @Autowired TeamService service;
    @Autowired CompetitionDeadlineNotifier deadlineNotifier;
    @Autowired TeamDeadlineNotifier teamDeadlineNotifier;
    @Autowired NotificationRepository notifications;
    @Autowired NotificationService notificationService;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired com.giut.server.notification.service.SystemNotificationService systemNotifications;
    @MockitoBean Clock clock;

    @Test
    void invitationAndApplicationEventsReachCorrectRecipients() {
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        when(clock.instant()).thenReturn(now);
        User leader = user();
        User applicant = user();
        User invitee = user();
        Team team = team(leader, (short) 5);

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
    void leaderHearsAboutLinkJoinAndThenOnlyThatTheTeamIsFull() {
        when(clock.instant()).thenReturn(Instant.parse("2026-01-01T00:00:00Z"));
        User leader = user();
        Team team = team(leader, (short) 3);
        String inviteUrl = service.createInviteLink(leader.getId(), team.getId(), "BACKEND").inviteUrl();
        User joined = user();
        User invitee = user();
        var invitation = service.inviteUser(leader.getId(), team.getId(), invitee.getId(), "BACKEND", null);

        service.joinViaInviteLink(joined.getId(), team.getId(), URI.create(inviteUrl).getFragment().substring("token=".length()));
        assertThat(typesOf(leader)).containsExactly(Notification.Type.TEAM_MEMBER_JOINED);

        service.acceptInvitation(invitee.getId(), team.getId(), invitation.applicationId());
        assertThat(typesOf(leader)).containsExactly(Notification.Type.TEAM_FULL, Notification.Type.TEAM_MEMBER_JOINED);
    }

    @Test
    void confirmationTransferAndDeletionReachOnlyThePeopleInvolved() {
        when(clock.instant()).thenReturn(Instant.parse("2026-01-01T00:00:00Z"));
        User leader = user();
        User member = user();
        User applicant = user();
        Team confirmed = team(leader, (short) 5);
        members.saveAndFlush(TeamMember.createMember(confirmed.getId(), member.getId(), "BACKEND"));
        service.applyTeam(applicant.getId(), confirmed.getId(),
                new ApplyTeamRequest("BACKEND", null, List.of(), null, null));

        // 링크로 먼저 합류해 지원이 대기로 남은 팀원과, 차단하기 전에 낸 지원이 남은 지원자
        User blocked = user();
        applications.saveAllAndFlush(List.of(
                TeamApplication.create(confirmed.getId(), member.getId(), "BACKEND", null),
                TeamApplication.create(confirmed.getId(), blocked.getId(), "BACKEND", null)));
        blocks.saveAndFlush(UserBlock.create(blocked, leader));

        service.confirmParticipation(leader.getId(), confirmed.getId());
        assertThat(typesOf(blocked)).isEmpty();
        assertThat(applications.findAllByTeamIdAndStatus(confirmed.getId(), TeamApplication.Status.PENDING)).isEmpty();
        assertThat(typesOf(member)).containsExactly(Notification.Type.TEAM_PARTICIPATION_CONFIRMED);
        assertThat(typesOf(applicant)).containsExactly(Notification.Type.TEAM_RECRUITMENT_ENDED);
        assertThat(typesOf(leader)).containsExactly(Notification.Type.TEAM_APPLICATION_RECEIVED);

        service.transferLeadership(leader.getId(), confirmed.getId(), member.getId());
        service.confirmParticipation(member.getId(), confirmed.getId());
        assertThat(typesOf(member)).containsExactly(
                Notification.Type.TEAM_LEADER_TRANSFERRED, Notification.Type.TEAM_PARTICIPATION_CONFIRMED);
        assertThat(typesOf(leader)).containsExactly(Notification.Type.TEAM_APPLICATION_RECEIVED);

        User deletedMember = user();
        Team deleted = team(leader, (short) 5);
        members.saveAndFlush(TeamMember.createMember(deleted.getId(), deletedMember.getId(), "BACKEND"));
        service.deleteTeam(leader.getId(), deleted.getId());
        assertThat(notifications.findPage(deletedMember.getId(), null, Limit.of(10))).singleElement().satisfies(n -> {
            assertThat(n.getNotificationType()).isEqualTo(Notification.Type.TEAM_DELETED);
            assertThat(n.getActionPath()).isNull();
        });
    }

    @Test
    void repeatedRequestsNotifyOncePerKoreanDayAndPointToTheLatestRequest() {
        when(clock.instant()).thenReturn(Instant.parse("2026-01-01T14:00:00Z"));
        User leader = user();
        User applicant = user();
        User invitee = user();
        Team team = team(leader, (short) 5);
        var apply = new ApplyTeamRequest("BACKEND", null, List.of(), null, null);

        var first = service.applyTeam(applicant.getId(), team.getId(), apply);
        service.cancelApplication(applicant.getId(), team.getId(), first.applicationId());
        var second = service.applyTeam(applicant.getId(), team.getId(), apply);
        assertThat(notifications.findPage(leader.getId(), null, Limit.of(10))).singleElement()
                .satisfies(n -> assertThat(n.getPayload()).contains("\"applicationId\":" + second.applicationId()));

        var invitation = service.inviteUser(leader.getId(), team.getId(), invitee.getId(), "BACKEND", null);
        service.rejectInvitation(invitee.getId(), team.getId(), invitation.applicationId());
        service.inviteUser(leader.getId(), team.getId(), invitee.getId(), "BACKEND", null);
        assertThat(typesOf(invitee)).containsExactly(Notification.Type.TEAM_INVITED);

        // 한국 시간으로 자정이 지나면 다시 알린다.
        when(clock.instant()).thenReturn(Instant.parse("2026-01-01T15:00:00Z"));
        service.cancelApplication(applicant.getId(), team.getId(), second.applicationId());
        service.applyTeam(applicant.getId(), team.getId(), apply);
        assertThat(typesOf(leader)).containsExactly(Notification.Type.TEAM_APPLICATION_RECEIVED,
                Notification.Type.TEAM_INVITATION_REJECTED, Notification.Type.TEAM_APPLICATION_RECEIVED);
    }

    @Test
    void readingANotificationWhileItsTargetChangesKeepsBoth() {
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        when(clock.instant()).thenReturn(now);
        User recipient = user();
        systemNotifications.send(List.of(recipient.getId()), "공지", "내용", null, "read-race");
        String dedupKey = "system:read-race:" + recipient.getId();
        TransactionTemplate other = new TransactionTemplate(transactionManager);
        other.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            Long id = notifications.findByDedupKey(dedupKey).orElseThrow().getId();
            other.executeWithoutResult(inner -> notificationService.markRead(recipient.getId(), id, now));
            notificationService.replacePayload(dedupKey, Map.of("applicationId", 2));
        });

        Notification saved = notifications.findByDedupKey(dedupKey).orElseThrow();
        assertThat(saved.getReadAt()).isEqualTo(now);
        assertThat(saved.getPayload()).contains("\"applicationId\":2");
    }

    private Team team(User leader, short maxMemberCount) {
        return team(leader, maxMemberCount, null);
    }

    private Team team(User leader, short maxMemberCount, Instant deadline) {
        Team team = teams.saveAndFlush(Team.create(competition(leader, deadline), leader, "테스트", null,
                Team.ActivityMode.ONLINE, maxMemberCount, (short) 1, Team.MeetingPlace.ANYWHERE));
        members.saveAndFlush(TeamMember.createLeader(team.getId(), leader.getId()));
        recruitments.saveAndFlush(TeamRecruitment.create(team.getId(), "BACKEND", (short) 3));
        return team;
    }

    private List<Notification.Type> typesOf(User user) {
        return notifications.findPage(user.getId(), null, Limit.of(10)).stream()
                .map(Notification::getNotificationType).toList();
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
    void scrapNoticeGoesOutOnceThreeKoreanDaysBeforeTheDeadline() {
        when(clock.instant()).thenReturn(Instant.parse("2026-01-01T03:00:00Z"));
        User user = user();
        // 한국 시간 1월 4일의 처음과 끝, 그리고 그 하루 앞뒤
        Competition first = competition(user, Instant.parse("2026-01-03T15:00:00Z"));
        Competition last = competition(user, Instant.parse("2026-01-04T14:59:59Z"));
        Competition tooSoon = competition(user, Instant.parse("2026-01-03T14:59:59Z"));
        Competition tooLate = competition(user, Instant.parse("2026-01-04T15:00:00Z"));
        scraps.saveAllAndFlush(Stream.of(first, last, tooSoon, tooLate)
                .map(competition -> CompetitionScrap.create(user, competition)).toList());

        deadlineNotifier.notifyUpcomingDeadlines();
        deadlineNotifier.notifyUpcomingDeadlines();

        var sent = notifications.findPage(user.getId(), null, Limit.of(20));
        assertThat(sent).extracting(Notification::getActionPath)
                .containsExactlyInAnyOrder("/competitions/" + first.getId(), "/competitions/" + last.getId());
        assertThat(sent).allSatisfy(n -> {
            assertThat(n.getNotificationType()).isEqualTo(Notification.Type.COMPETITION_DEADLINE_SOON);
            assertThat(n.getTitle()).contains("1월 4일");
            assertThat(n.getPayload()).contains("\"competitionId\":");
        });
    }

    @Test
    void unconfirmedTeamLeadersHearOnceTheDayBeforeTheDeadline() {
        when(clock.instant()).thenReturn(Instant.parse("2026-01-01T03:00:00Z"));
        User leader = user();
        Instant tomorrow = Instant.parse("2026-01-02T14:59:59Z");
        Team recruiting = team(leader, (short) 5, tomorrow);
        Team full = team(leader, (short) 5, tomorrow);
        full.closeRecruitment();
        Team confirmed = team(leader, (short) 5, tomorrow);
        confirmed.confirmParticipation(clock.instant());
        Team deleted = team(leader, (short) 5, tomorrow);
        deleted.archive();
        teams.saveAllAndFlush(List.of(full, confirmed, deleted));
        team(leader, (short) 5, Instant.parse("2026-01-01T14:59:59Z"));
        team(leader, (short) 5, Instant.parse("2026-01-02T15:00:00Z"));

        teamDeadlineNotifier.notifyTomorrowDeadlines();
        teamDeadlineNotifier.notifyTomorrowDeadlines();

        assertThat(notifications.findPage(leader.getId(), null, Limit.of(20))).extracting(Notification::getActionPath)
                .containsExactlyInAnyOrder("/teams/" + recruiting.getId(), "/teams/" + full.getId());
        assertThat(typesOf(leader)).containsOnly(Notification.Type.TEAM_DEADLINE_SOON);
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
