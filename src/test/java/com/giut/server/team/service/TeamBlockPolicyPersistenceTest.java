package com.giut.server.team.service;

import com.giut.server.auth.security.JwtProvider;
import com.giut.server.competition.entity.Competition;
import com.giut.server.competition.repository.CompetitionRepository;
import com.giut.server.profile.dto.request.CreateProfileReportRequest;
import com.giut.server.profile.entity.ProfileReport;
import com.giut.server.profile.entity.UserProfile;
import com.giut.server.profile.repository.ProfileReportRepository;
import com.giut.server.profile.repository.UserProfileRepository;
import com.giut.server.team.dto.request.ApplyTeamRequest;
import com.giut.server.team.dto.response.TeamApplicationResponse;
import com.giut.server.team.dto.response.TeamInviteLinkResponse;
import com.giut.server.team.entity.Team;
import com.giut.server.team.entity.TeamApplication;
import com.giut.server.team.entity.TeamMember;
import com.giut.server.team.entity.TeamRecruitment;
import com.giut.server.team.repository.TeamApplicationRepository;
import com.giut.server.team.repository.TeamInviteLinkRepository;
import com.giut.server.team.repository.TeamMemberRepository;
import com.giut.server.team.repository.TeamRecruitmentRepository;
import com.giut.server.team.repository.TeamRepository;
import com.giut.server.user.entity.User;
import com.giut.server.user.entity.UserBlock;
import com.giut.server.user.repository.UserBlockRepository;
import com.giut.server.user.repository.UserRepository;
import com.giut.server.user.service.UserBlockService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:team_block_policy;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.flyway.enabled=false",
        "jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "DISCORD_ALERT_WEBHOOK_URL=",
        "DISCORD_SLOW_API_WEBHOOK_URL=",
        "DISCORD_PROFILE_REPORT_ENABLED=false",
        "app.team-invite.frontend-base-url=https://example.com",
        "app.ai-extraction.jobs.worker-enabled=false",
        "app.push.worker-enabled=false"
})
class TeamBlockPolicyPersistenceTest {

    private static final String ROLE_CODE = "BACKEND_DEVELOPER";
    private static final ApplyTeamRequest APPLY_REQUEST =
            new ApplyTeamRequest(ROLE_CODE, null, List.of(), null, List.of());

    @Autowired TeamService teamService;
    @Autowired TeamJoinService teamJoinService;
    @Autowired UserBlockService blockService;
    @Autowired UserRepository users;
    @Autowired UserBlockRepository blocks;
    @Autowired CompetitionRepository competitions;
    @Autowired TeamRepository teams;
    @Autowired TeamMemberRepository members;
    @Autowired TeamRecruitmentRepository recruitments;
    @Autowired TeamApplicationRepository applications;
    @Autowired TeamInviteLinkRepository inviteLinks;
    @Autowired UserProfileRepository profiles;
    @Autowired ProfileReportRepository reports;
    @Autowired WebApplicationContext context;
    @Autowired JwtProvider jwt;
    @MockitoSpyBean Clock clock;

    private MockMvc mvc;
    private User leader;
    private User other;
    private Team team;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        leader = createUser("팀장");
        other = createUser("상대방");
        team = createTeam(leader);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void blockedPairCannotApplyInviteOrJoinWhicheverSideBlocked(boolean leaderBlocks) throws Exception {
        TeamInviteLinkResponse link = teamService.createInviteLink(leader.getId(), team.getId(), ROLE_CODE);
        block(leaderBlocks);

        expectBlocked(other, "/applications", "{\"roleCode\":\"" + ROLE_CODE + "\",\"answers\":[]}");
        expectBlocked(leader, "/invitations",
                "{\"inviteeUserId\":" + other.getId() + ",\"roleCode\":\"" + ROLE_CODE + "\"}");
        expectBlocked(other, "/invite-links/accept", "{\"token\":\"" + tokenFrom(link) + "\"}");

        assertThat(teamService.previewInviteLink(other.getId(), team.getId(), tokenFrom(link)).joinable()).isFalse();
        assertThat(applications.findAllByUserIdOrderByAppliedAtDesc(other.getId())).isEmpty();
        assertThat(members.findByTeamIdAndUserId(team.getId(), other.getId())).isEmpty();
        assertThat(inviteLinks.findById(link.inviteLinkId()).orElseThrow().getUsedAt()).isNull();
    }

    @Test
    void requestsLeftFromBeforeThisPolicyCannotBeAcceptedButCanBeRejectedOrCanceled() throws Exception {
        blocks.saveAndFlush(UserBlock.create(other, leader));
        TeamApplication toCancel = pendingApplication(team, other);
        TeamApplication toReject = pendingApplication(team, other);
        TeamApplication invitation = pendingInvitation(team, other);

        expectBlocked(leader, "/applications/" + toCancel.getId() + "/approve",
                "{\"roleCode\":\"" + ROLE_CODE + "\"}");
        expectBlocked(other, "/invitations/" + invitation.getId() + "/accept", "{}");
        assertThat(statusOf(toCancel)).isEqualTo(TeamApplication.Status.PENDING);
        assertThat(statusOf(invitation)).isEqualTo(TeamApplication.Status.PENDING);
        assertThat(members.findByTeamIdAndUserId(team.getId(), other.getId())).isEmpty();

        teamService.cancelApplication(other.getId(), team.getId(), toCancel.getId());
        teamService.rejectApplication(leader.getId(), team.getId(), toReject.getId(), null);
        teamService.rejectInvitation(other.getId(), team.getId(), invitation.getId());
        assertThat(statusOf(toCancel)).isEqualTo(TeamApplication.Status.CANCELED);
        assertThat(statusOf(toReject)).isEqualTo(TeamApplication.Status.REJECTED);
        assertThat(statusOf(invitation)).isEqualTo(TeamApplication.Status.REJECTED);
    }

    @Test
    void blockWithNonLeaderMemberDoesNotRestrictApplyInviteOrJoin() {
        User member = createUser("일반 팀원");
        members.save(TeamMember.createMember(team.getId(), member.getId(), ROLE_CODE));
        TeamInviteLinkResponse link = teamService.createInviteLink(leader.getId(), team.getId(), ROLE_CODE);
        blockService.block(other.getId(), member.getId());
        blockService.block(member.getId(), other.getId());

        Long applicationId = teamService.applyTeam(other.getId(), team.getId(), APPLY_REQUEST).applicationId();
        teamService.cancelApplication(other.getId(), team.getId(), applicationId);
        Long invitationId = invite().applicationId();
        teamService.rejectInvitation(other.getId(), team.getId(), invitationId);
        assertThat(teamService.previewInviteLink(other.getId(), team.getId(), tokenFrom(link)).joinable()).isTrue();
        teamService.joinViaInviteLink(other.getId(), team.getId(), tokenFrom(link));

        assertThat(members.existsByTeamIdAndUserIdAndStatus(
                team.getId(), other.getId(), TeamMember.Status.ACTIVE)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void blockCancelsOnlyPendingRequestsBetweenThePair(boolean leaderBlocks) {
        User bystander = createUser("다른 사람");
        Team closedTeam = createTeam(leader);
        closedTeam.closeRecruitment();
        teams.save(closedTeam);
        Team otherLeadsTeam = createTeam(other);
        Team bystanderTeam = createTeam(bystander);

        TeamApplication applied = pendingApplication(team, other);
        TeamApplication invitedToClosedTeam = pendingInvitation(closedTeam, other);
        TeamApplication leaderAppliedToOther = pendingApplication(otherLeadsTeam, leader);
        TeamApplication bystanderApplied = pendingApplication(team, bystander);
        TeamApplication appliedToBystander = pendingApplication(bystanderTeam, other);
        TeamApplication approved = pendingApplication(team, other);
        approved.approve(ROLE_CODE);
        applications.saveAndFlush(approved);
        TeamApplication rejected = pendingInvitation(team, other);
        rejected.reject(null);
        applications.saveAndFlush(rejected);

        block(leaderBlocks);

        assertThat(List.of(statusOf(applied), statusOf(invitedToClosedTeam), statusOf(leaderAppliedToOther)))
                .containsOnly(TeamApplication.Status.CANCELED);
        assertThat(List.of(statusOf(bystanderApplied), statusOf(appliedToBystander)))
                .containsOnly(TeamApplication.Status.PENDING);
        assertThat(statusOf(approved)).isEqualTo(TeamApplication.Status.APPROVED);
        assertThat(statusOf(rejected)).isEqualTo(TeamApplication.Status.REJECTED);
    }

    @Test
    void reportBlocksTheTargetAndCancelsPendingRequestsInBothDirections() {
        createPublicProfile(other);
        TeamApplication applied = pendingApplication(team, other);
        TeamApplication leaderAppliedToOther = pendingApplication(createTeam(other), leader);

        Long reportId = teamJoinService.reportProfile(leader.getId(), other.getId(),
                new CreateProfileReportRequest(ProfileReport.Reason.OTHER, null)).id();

        assertThat(reports.existsById(reportId)).isTrue();
        assertThat(blocks.existsByBlocker_IdAndBlockedUser_Id(leader.getId(), other.getId())).isTrue();
        assertThat(List.of(statusOf(applied), statusOf(leaderAppliedToOther)))
                .containsOnly(TeamApplication.Status.CANCELED);
    }

    @Test
    void unblockDoesNotRestoreCanceledRequestAndAllowsNewOnes() {
        TeamApplication canceled = pendingApplication(team, other);
        blockService.block(leader.getId(), other.getId());
        blockService.unblock(leader.getId(), other.getId());
        assertThat(statusOf(canceled)).isEqualTo(TeamApplication.Status.CANCELED);

        Long reappliedId = teamService.applyTeam(other.getId(), team.getId(), APPLY_REQUEST).applicationId();
        assertThat(applications.findById(reappliedId).orElseThrow().getStatus())
                .isEqualTo(TeamApplication.Status.PENDING);
        teamService.cancelApplication(other.getId(), team.getId(), reappliedId);

        Long invitationId = invite().applicationId();
        assertThat(applications.findById(invitationId).orElseThrow().getStatus())
                .isEqualTo(TeamApplication.Status.PENDING);
        assertThat(statusOf(canceled)).isEqualTo(TeamApplication.Status.CANCELED);
    }

    @Test
    void rejectedApplicationBlocksOnlySameTeamUntilExactly24Hours() throws Exception {
        Instant rejectedAt = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        doReturn(rejectedAt).when(clock).instant();
        TeamApplication application = pendingApplication(team, other);
        teamService.rejectApplication(leader.getId(), team.getId(), application.getId(), null);
        assertThat(applications.findById(application.getId()).orElseThrow().getDecidedAt()).isEqualTo(rejectedAt);

        Team differentTeam = createTeam(leader);
        submitApplication(differentTeam).andExpect(status().isCreated());

        doReturn(rejectedAt.plus(Duration.ofHours(24)).minusMillis(1)).when(clock).instant();
        submitApplication(team).andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("지원이 거절된 시각부터 24시간이 지나야 같은 팀에 다시 지원할 수 있습니다."));
        assertThat(applications.findAllByUserIdAndTypeOrderByAppliedAtDesc(other.getId(), TeamApplication.Type.APPLICATION))
                .filteredOn(request -> request.getTeamId().equals(team.getId())).hasSize(1);

        doReturn(rejectedAt.plus(Duration.ofHours(24))).when(clock).instant();
        submitApplication(team).andExpect(status().isCreated());
    }

    @Test
    void rejectingAnInvitationDoesNotBlockApplyingToTheTeam() throws Exception {
        TeamApplication invitation = pendingInvitation(team, other);
        teamService.rejectInvitation(other.getId(), team.getId(), invitation.getId());
        submitApplication(team).andExpect(status().isCreated());
    }

    private org.springframework.test.web.servlet.ResultActions submitApplication(Team target) throws Exception {
        String path = "/api/teams/" + target.getId() + "/applications";
        return mvc.perform(post(path).servletPath(path)
                .header("Authorization", "Bearer " + jwt.generateAccessToken(other))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"roleCode":"%s","answers":[]}
                        """.formatted(ROLE_CODE)));
    }

    private void expectBlocked(User actor, String suffix, String body) throws Exception {
        String path = "/api/teams/" + team.getId() + suffix;
        mvc.perform(post(path).servletPath(path)
                        .header("Authorization", "Bearer " + jwt.generateAccessToken(actor))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("해당 사용자와 상호작용할 수 없습니다."));
    }

    private void block(boolean leaderBlocks) {
        blockService.block(leaderBlocks ? leader.getId() : other.getId(), leaderBlocks ? other.getId() : leader.getId());
    }

    private TeamApplicationResponse invite() {
        return teamService.inviteUser(leader.getId(), team.getId(), other.getId(), ROLE_CODE, null);
    }

    private TeamApplication pendingApplication(Team target, User applicant) {
        return applications.saveAndFlush(
                TeamApplication.create(target.getId(), applicant.getId(), ROLE_CODE, null));
    }

    private TeamApplication pendingInvitation(Team target, User invitee) {
        return applications.saveAndFlush(
                TeamApplication.createInvitation(target.getId(), invitee.getId(), ROLE_CODE, null));
    }

    private TeamApplication.Status statusOf(TeamApplication application) {
        return applications.findById(application.getId()).orElseThrow().getStatus();
    }

    private String tokenFrom(TeamInviteLinkResponse link) {
        return URI.create(link.inviteUrl()).getFragment().substring("token=".length());
    }

    private void createPublicProfile(User owner) {
        profiles.saveAndFlush(UserProfile.create(owner,
                UserProfile.DepartmentType.COMPUTER_SCIENCE, UserProfile.ActivityStatus.LOOKING_FOR_TEAM,
                (short) 3, null, null, "소개", true, "[\"DEVELOPMENT\"]"));
    }

    private Team createTeam(User owner) {
        Instant now = Instant.now();
        Competition competition = competitions.save(Competition.create(
                "차단 테스트 공모전", Competition.Category.WEB_MOBILE_IT, "주최사", "대학생", "공모전 소개",
                now.minusSeconds(3600), now.plusSeconds(3600),
                Competition.PublicationStatus.PUBLISHED, Competition.VerificationStatus.MANUALLY_VERIFIED, owner));
        Team created = teams.save(Team.create(competition, owner, "차단 테스트 팀", null,
                Team.ActivityMode.HYBRID, (short) 4, (short) 1, Team.MeetingPlace.CAMPUS));
        members.save(TeamMember.createLeader(created.getId(), owner.getId()));
        recruitments.save(TeamRecruitment.create(created.getId(), ROLE_CODE, (short) 2));
        return created;
    }

    private User createUser(String nickname) {
        return users.save(User.createAdmin(UUID.randomUUID() + "@example.com", "encoded", nickname));
    }
}
