package com.giut.server.team.service;

import com.giut.server.global.exception.ForbiddenException;
import com.giut.server.global.exception.ConflictException;
import com.giut.server.global.exception.ResourceNotFoundException;

import com.giut.server.team.dto.request.CreateTeamRequest;
import com.giut.server.team.dto.request.UpdateTeamRequest;
import com.giut.server.team.dto.response.ApproveTeamApplicationResponse;
import com.giut.server.team.dto.response.TeamDetailResponse;
import com.giut.server.team.dto.response.MyTeamListResponse;
import com.giut.server.team.dto.response.TeamPageResponse;
import com.giut.server.competition.entity.Competition;
import com.giut.server.team.entity.Team;
import com.giut.server.team.entity.TeamApplication;
import com.giut.server.team.entity.TeamMember;
import com.giut.server.team.entity.TeamRecruitment;
import com.giut.server.team.entity.TeamApplicationQuestion;
import com.giut.server.user.entity.User;
import com.giut.server.competition.repository.CompetitionRepository;
import com.giut.server.profile.entity.ProfileRole;
import com.giut.server.profile.repository.ProfileRoleRepository;
import com.giut.server.team.repository.TeamApplicationAnswerRepository;
import com.giut.server.team.repository.TeamApplicationQuestionRepository;
import com.giut.server.team.repository.TeamApplicationRepository;
import com.giut.server.team.repository.TeamMemberRepository;
import com.giut.server.team.repository.TeamRecruitmentRepository;
import com.giut.server.team.repository.TeamRepository;
import com.giut.server.team.repository.TeamScrapRepository;
import com.giut.server.user.repository.UserRepository;
import com.giut.server.user.service.UserBlockService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.test.util.ReflectionTestUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TeamServiceTest {

    @Mock TeamRepository teamRepository;
    @Mock TeamScrapRepository teamScrapRepository;
    @Mock TeamRecruitmentRepository teamRecruitmentRepository;
    @Mock TeamMemberRepository teamMemberRepository;
    @Mock TeamApplicationRepository teamApplicationRepository;
    @Mock TeamApplicationQuestionRepository teamApplicationQuestionRepository;
    @Mock TeamApplicationAnswerRepository teamApplicationAnswerRepository;
    @Mock CompetitionRepository competitionRepository;
    @Mock UserRepository userRepository;
    @Mock ProfileRoleRepository profileRoleRepository;
    @Mock UserBlockService userBlockService;
    @Mock Clock clock;
    @Mock TeamNotifier teamNotifier;

    @InjectMocks TeamService teamService;

    @Test
    void rejectsAnotherRecruitingTeamForSameLeaderAndCompetition() {
        User leader = mock(User.class);
        Competition competition = mock(Competition.class);
        when(leader.getStatus()).thenReturn(User.Status.ACTIVE);
        when(competition.getId()).thenReturn(1L);
        when(userRepository.findByIdForUpdate(12L)).thenReturn(Optional.of(leader));
        when(competitionRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(competition));
        stubLeaderRole();
        when(teamRepository.existsByCompetition_IdAndLeader_IdAndStatus(
                1L, 12L, Team.Status.RECRUITING)).thenReturn(true);

        assertThrows(ConflictException.class, () -> teamService.createTeam(12L, createRequest(1L)));
        verify(teamRepository, never()).save(any(Team.class));
    }

    @Test
    void createsTeamWhenNoRecruitingTeamExists() {
        User leader = mock(User.class);
        Competition competition = mock(Competition.class);
        when(leader.getStatus()).thenReturn(User.Status.ACTIVE);
        when(leader.getId()).thenReturn(12L);
        when(competition.getId()).thenReturn(1L);
        when(userRepository.findByIdForUpdate(12L)).thenReturn(Optional.of(leader));
        when(competitionRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(competition));
        stubLeaderRole();
        when(teamRepository.save(any(Team.class))).thenAnswer(invocation -> {
            Team team = invocation.getArgument(0);
            ReflectionTestUtils.setField(team, "id", 10L);
            return team;
        });

        assertEquals(10L, teamService.createTeam(12L, createRequest(1L)).teamId());
        verify(teamRepository).existsByCompetition_IdAndLeader_IdAndStatus(
                1L, 12L, Team.Status.RECRUITING);
        verify(teamMemberRepository).save(any(TeamMember.class));
    }

    @Test
    void cannotCreateTeamForArchivedCompetition() {
        User leader = mock(User.class);
        Competition competition = mock(Competition.class);
        when(leader.getStatus()).thenReturn(User.Status.ACTIVE);
        when(userRepository.findByIdForUpdate(12L)).thenReturn(Optional.of(leader));
        when(competitionRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(competition));
        when(competition.getPublicationStatus()).thenReturn(Competition.PublicationStatus.ARCHIVED);

        assertThrows(ResourceNotFoundException.class, () -> teamService.createTeam(12L, createRequest(1L)));
        verify(teamRepository, never()).save(any(Team.class));
        verify(teamMemberRepository, never()).save(any(TeamMember.class));
    }

    @Test
    void cannotCreateTeamAfterCompetitionApplicationDeadline() {
        Instant now = Instant.parse("2026-11-12T10:00:00Z");
        User leader = mock(User.class);
        Competition competition = mock(Competition.class);
        when(leader.getStatus()).thenReturn(User.Status.ACTIVE);
        when(userRepository.findByIdForUpdate(12L)).thenReturn(Optional.of(leader));
        when(competitionRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(competition));
        when(competition.getApplicationEndAt()).thenReturn(now.minusSeconds(1));
        when(clock.instant()).thenReturn(now);

        ConflictException exception = assertThrows(
                ConflictException.class,
                () -> teamService.createTeam(12L, createRequest(1L))
        );

        assertEquals("모집이 마감된 공모전에는 팀을 생성할 수 없습니다.", exception.getMessage());
        verify(teamRepository, never()).save(any(Team.class));
        verify(teamMemberRepository, never()).save(any(TeamMember.class));
    }

    @Test
    void cannotCreateTeamAtExactCompetitionApplicationDeadline() {
        Instant now = Instant.parse("2026-11-12T10:00:00Z");
        User leader = mock(User.class);
        Competition competition = mock(Competition.class);
        when(leader.getStatus()).thenReturn(User.Status.ACTIVE);
        when(userRepository.findByIdForUpdate(12L)).thenReturn(Optional.of(leader));
        when(competitionRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(competition));
        when(competition.getApplicationEndAt()).thenReturn(now);
        when(clock.instant()).thenReturn(now);

        assertThrows(
                ConflictException.class,
                () -> teamService.createTeam(12L, createRequest(1L))
        );

        verify(teamRepository, never()).save(any(Team.class));
    }

    @Test
    void canCreateTeamBeforeCompetitionApplicationDeadline() {
        Instant now = Instant.parse("2026-11-12T10:00:00Z");
        User leader = mock(User.class);
        Competition competition = mock(Competition.class);
        when(leader.getStatus()).thenReturn(User.Status.ACTIVE);
        when(leader.getId()).thenReturn(12L);
        when(competition.getId()).thenReturn(1L);
        when(competition.getApplicationEndAt()).thenReturn(now.plusSeconds(1));
        when(clock.instant()).thenReturn(now);
        when(userRepository.findByIdForUpdate(12L)).thenReturn(Optional.of(leader));
        when(competitionRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(competition));
        stubLeaderRole();
        when(teamRepository.save(any(Team.class))).thenAnswer(invocation -> {
            Team team = invocation.getArgument(0);
            ReflectionTestUtils.setField(team, "id", 10L);
            return team;
        });

        assertEquals(10L, teamService.createTeam(12L, createRequest(1L)).teamId());
        verify(teamRepository).save(any(Team.class));
    }

    @Test
    void legacyCompetitionWithoutApplicationDeadlineStillAllowsTeamCreation() {
        User leader = mock(User.class);
        Competition competition = mock(Competition.class);
        when(leader.getStatus()).thenReturn(User.Status.ACTIVE);
        when(leader.getId()).thenReturn(12L);
        when(competition.getId()).thenReturn(1L);
        when(competition.getApplicationEndAt()).thenReturn(null);
        when(userRepository.findByIdForUpdate(12L)).thenReturn(Optional.of(leader));
        when(competitionRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(competition));
        stubLeaderRole();
        when(teamRepository.save(any(Team.class))).thenAnswer(invocation -> {
            Team team = invocation.getArgument(0);
            ReflectionTestUtils.setField(team, "id", 10L);
            return team;
        });

        assertEquals(10L, teamService.createTeam(12L, createRequest(1L)).teamId());
        verify(teamRepository).save(any(Team.class));
        verify(clock, never()).instant();
    }

    @Test
    void listShowsActiveMemberCountsAndBookmarkOnlyForCurrentUser() {
        Team first = team(12L);
        Team second = team(13L);
        ReflectionTestUtils.setField(first, "id", 1L);
        ReflectionTestUtils.setField(second, "id", 2L);
        when(teamRepository.findAllByCompetition_IdAndCompetition_PublicationStatusNotAndStatus(
                org.mockito.ArgumentMatchers.eq(3L),
                org.mockito.ArgumentMatchers.eq(Competition.PublicationStatus.ARCHIVED),
                org.mockito.ArgumentMatchers.eq(Team.Status.RECRUITING),
                any(Pageable.class))).thenReturn(new PageImpl<>(List.of(first, second)));
        when(teamScrapRepository.findScrappedTeamIds(15L, List.of(1L, 2L)))
                .thenReturn(List.of(2L));
        TeamMemberRepository.TeamMemberCount secondTeamCount = memberCount(2L, 3L);
        when(teamMemberRepository.countByTeamIdsAndStatus(List.of(1L, 2L), TeamMember.Status.ACTIVE))
                .thenReturn(List.of(secondTeamCount));

        TeamPageResponse response = teamService.getRecruitingTeams(15L, 3L, 0, 10);

        assertEquals(0L, response.teams().get(0).currentMemberCount());
        assertEquals(3L, response.teams().get(1).currentMemberCount());
        assertFalse(response.teams().get(0).scrapped());
        assertTrue(response.teams().get(1).scrapped());
    }

    @Test
    void listRejectsPageBeyondQueryLimit() {
        when(teamRepository.findAllByCompetition_IdAndCompetition_PublicationStatusNotAndStatus(
                any(), any(), any(), any(Pageable.class))).thenReturn(Page.empty());

        assertTrue(teamService.getRecruitingTeams(15L, 3L, 107_374_182, 20).teams().isEmpty());

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> teamService.getRecruitingTeams(15L, 3L, 107_374_183, 20));
        assertEquals("요청한 페이지가 너무 큽니다.", exception.getMessage());
    }

    @Test
    void listsTeamsWhereCurrentUserIsLeaderOrMember() {
        Team leaderTeam = team(15L);
        Team memberTeam = team(20L);
        ReflectionTestUtils.setField(leaderTeam, "id", 2L);
        ReflectionTestUtils.setField(memberTeam, "id", 1L);

        TeamMember leaderMembership = TeamMember.createLeader(2L, 15L);
        TeamMember memberMembership = TeamMember.createMember(1L, 15L, "BACKEND_DEVELOPER");
        when(teamMemberRepository.findAllByUserIdAndStatus(15L, TeamMember.Status.ACTIVE))
                .thenReturn(List.of(leaderMembership, memberMembership));
        TeamMemberRepository.TeamMemberCount leaderCount = memberCount(2L, 3L);
        TeamMemberRepository.TeamMemberCount memberCount = memberCount(1L, 4L);
        when(teamMemberRepository.countByTeamIdsAndStatus(
                List.of(2L, 1L), TeamMember.Status.ACTIVE))
                .thenReturn(List.of(leaderCount, memberCount));
        when(teamRepository.findAllByIdsExcludingStatusOrderByIdDesc(
                List.of(2L, 1L), Team.Status.ARCHIVED))
                .thenReturn(List.of(leaderTeam, memberTeam));

        MyTeamListResponse response = teamService.getMyTeams(15L);

        assertEquals(2, response.teams().size());
        assertEquals(TeamMember.Role.LEADER, response.teams().get(0).myRole());
        assertEquals(TeamMember.Role.MEMBER, response.teams().get(1).myRole());
        assertEquals("BACKEND_DEVELOPER", response.teams().get(1).myRoleCode());
        assertEquals(3L, response.teams().get(0).currentMemberCount());
        assertEquals(4L, response.teams().get(1).currentMemberCount());
    }

    @Test
    void returnsEmptyMyTeamListWhenUserHasNoActiveMembership() {
        when(teamMemberRepository.findAllByUserIdAndStatus(15L, TeamMember.Status.ACTIVE))
                .thenReturn(List.of());

        MyTeamListResponse response = teamService.getMyTeams(15L);

        assertTrue(response.teams().isEmpty());
        verify(teamRepository, never()).findAllByIdsExcludingStatusOrderByIdDesc(any(), any());
    }

    @Test
    void detailShowsCurrentUsersBookmarkStatus() {
        Team team = team(12L);
        when(teamRepository.findWithCollaborationToolsById(1L)).thenReturn(Optional.of(team));
        when(teamMemberRepository.findAllByTeamIdAndStatus(1L, TeamMember.Status.ACTIVE))
                .thenReturn(List.of());
        when(teamApplicationQuestionRepository.findAllByTeamIdAndStatusOrderByDisplayOrderAsc(
                1L, TeamApplicationQuestion.Status.ACTIVE)).thenReturn(List.of());
        when(teamRecruitmentRepository.findAllWithFilledCount(1L, TeamMember.Status.ACTIVE, TeamMember.Role.MEMBER)).thenReturn(List.of());
        when(teamScrapRepository.existsByUser_IdAndTeam_Id(15L, 1L)).thenReturn(true);

        TeamDetailResponse response = teamService.getTeamDetail(1L, 15L);

        assertTrue(response.scrapped());
    }

    @Test
    void leaderUpdatesTeamInformation() {
        Team team = team(10L);
        when(teamRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(team));
        when(teamRepository.findWithCollaborationToolsById(1L)).thenReturn(Optional.of(team));
        when(teamMemberRepository.countByTeamIdAndStatus(1L, TeamMember.Status.ACTIVE))
                .thenReturn(2L);
        when(teamMemberRepository.findAllByTeamIdAndStatus(1L, TeamMember.Status.ACTIVE))
                .thenReturn(List.of());
        when(teamApplicationQuestionRepository.findAllByTeamIdAndStatusOrderByDisplayOrderAsc(
                1L, TeamApplicationQuestion.Status.ACTIVE)).thenReturn(List.of());
        when(teamRecruitmentRepository.findAllWithFilledCount(1L, TeamMember.Status.ACTIVE, TeamMember.Role.MEMBER)).thenReturn(List.of());

        TeamDetailResponse response = teamService.updateTeam(
                10L,
                1L,
                new UpdateTeamRequest(
                        "수정된 팀",
                        "수정된 소개",
                        Team.ActivityMode.HYBRID,
                        (short) 5,
                        (short) 2,
                        Team.MeetingPlace.SEOUL,
                        List.of(Team.CollaborationTool.DISCORD),
                        null
                )
        );

        assertEquals("수정된 팀", response.name());
        assertEquals("수정된 소개", response.description());
        assertEquals(Team.ActivityMode.HYBRID, response.activityMode());
        assertEquals((short) 5, response.maxMemberCount());
        assertEquals((short) 2, response.weeklyMeetingCount());
        assertEquals(Team.MeetingPlace.SEOUL, response.meetingPlace());
    }

    @Test
    void updateRejectsMemberLimitBelowCurrentMemberCount() {
        Team team = team(10L);
        when(teamRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(team));
        when(teamMemberRepository.countByTeamIdAndStatus(1L, TeamMember.Status.ACTIVE))
                .thenReturn(4L);

        assertThrows(ConflictException.class, () -> teamService.updateTeam(
                10L,
                1L,
                new UpdateTeamRequest(
                        "수정된 팀",
                        null,
                        Team.ActivityMode.ONLINE,
                        (short) 3,
                        (short) 1,
                        null,
                        List.of(Team.CollaborationTool.DISCORD),
                        null
                )
        ));
    }

    @Test
    void nonLeaderCannotUpdateTeam() {
        Team team = team(10L);
        when(teamRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(team));

        assertThrows(ForbiddenException.class, () -> teamService.updateTeam(
                11L,
                1L,
                new UpdateTeamRequest(
                        "수정된 팀",
                        null,
                        Team.ActivityMode.ONLINE,
                        (short) 4,
                        (short) 1,
                        null,
                        List.of(Team.CollaborationTool.DISCORD),
                        null
                )
        ));
    }

    @Test
    void leaderArchivesTeamAndCancelsPendingApplications() {
        Team team = team(10L);
        TeamApplication first = TeamApplication.create(1L, 11L, "BACKEND", null);
        TeamApplication second = TeamApplication.create(1L, 12L, "FRONTEND", null);
        when(teamRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(team));
        when(teamApplicationRepository.findAllByTeamIdAndStatus(1L, TeamApplication.Status.PENDING))
                .thenReturn(List.of(first, second));

        teamService.deleteTeam(10L, 1L);

        assertEquals(Team.Status.ARCHIVED, team.getStatus());
        assertEquals(TeamApplication.Status.CANCELED, first.getStatus());
        assertEquals(TeamApplication.Status.CANCELED, second.getStatus());

        when(teamRepository.findWithCollaborationToolsById(1L)).thenReturn(Optional.of(team));
        assertThrows(ResourceNotFoundException.class, () -> teamService.getTeamDetail(1L, 10L));
    }

    @Test
    void activeMemberCanLeaveWithoutChangingTeamStatus() {
        Team team = Team.create(mock(Competition.class), mock(User.class), "테스트 팀", null,
                Team.ActivityMode.ONLINE, (short) 4, (short) 1, Team.MeetingPlace.CAMPUS);
        ReflectionTestUtils.setField(team, "id", 1L);
        TeamMember member = TeamMember.createMember(1L, 11L, "BACKEND");
        when(teamRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(team));
        when(teamMemberRepository.findByTeamIdAndUserId(1L, 11L)).thenReturn(Optional.of(member));

        teamService.leaveTeam(11L, 1L);

        assertEquals(TeamMember.Status.LEFT, member.getStatus());
        assertEquals(Team.Status.RECRUITING, team.getStatus());
        assertThrows(ResourceNotFoundException.class, () -> teamService.leaveTeam(11L, 1L));
    }

    @Test
    void leaderCannotLeaveTeam() {
        Team team = Team.create(mock(Competition.class), mock(User.class), "테스트 팀", null,
                Team.ActivityMode.ONLINE, (short) 4, (short) 1, Team.MeetingPlace.CAMPUS);
        ReflectionTestUtils.setField(team, "id", 1L);
        TeamMember leader = TeamMember.createLeader(1L, 10L);
        when(teamRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(team));
        when(teamMemberRepository.findByTeamIdAndUserId(1L, 10L)).thenReturn(Optional.of(leader));

        assertThrows(ConflictException.class, () -> teamService.leaveTeam(10L, 1L));
        assertEquals(TeamMember.Status.ACTIVE, leader.getStatus());
    }

    @Test
    void nonLeaderCannotDeleteTeam() {
        Team team = team(10L);
        when(teamRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(team));

        assertThrows(ForbiddenException.class, () -> teamService.deleteTeam(11L, 1L));
        assertEquals(Team.Status.RECRUITING, team.getStatus());
    }

    @Test
    void approvalAssignsRoleAndAddsMember() {
        when(userRepository.findByIdForUpdate(11L)).thenReturn(Optional.of(
                User.createOAuthUser("join@example.com", "지원자", User.OAuthProvider.KAKAO, "join-test")));

        Team team = team(10L);
        ReflectionTestUtils.setField(team, "id", 1L);
        TeamApplication application = TeamApplication.create(1L, 11L, "BACKEND", "지원합니다.");
        ReflectionTestUtils.setField(application, "id", 2L);
        TeamRecruitment recruitment = TeamRecruitment.create(1L, "FRONTEND", (short) 1);
        when(teamRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(team));
        when(teamApplicationRepository.findByIdAndTeamId(2L, 1L)).thenReturn(Optional.of(application));
        when(teamRecruitmentRepository.findByTeamIdAndRoleCode(1L, "FRONTEND"))
                .thenReturn(Optional.of(recruitment));
        when(teamMemberRepository.save(any(TeamMember.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        ApproveTeamApplicationResponse response = teamService.approveApplication(10L, 1L, 2L, "FRONTEND");

        ArgumentCaptor<TeamMember> member = ArgumentCaptor.forClass(TeamMember.class);
        verify(teamMemberRepository).save(member.capture());
        assertEquals(TeamApplication.Status.APPROVED, application.getStatus());
        assertEquals("FRONTEND", application.getAssignedRoleCode());
        assertEquals("FRONTEND", member.getValue().getRoleCode());
        assertEquals("FRONTEND", response.roleCode());
    }

    @Test
    void approvalReactivatesPreviousMembership() {
        when(userRepository.findByIdForUpdate(11L)).thenReturn(Optional.of(
                User.createOAuthUser("join@example.com", "지원자", User.OAuthProvider.KAKAO, "join-test")));

        Team team = team(10L);
        ReflectionTestUtils.setField(team, "id", 1L);
        TeamMember previousMember = TeamMember.createMember(1L, 11L, "BACKEND");
        previousMember.leave();
        TeamApplication application = TeamApplication.create(1L, 11L, "FRONTEND", null);
        ReflectionTestUtils.setField(application, "id", 2L);
        TeamRecruitment recruitment = TeamRecruitment.create(1L, "FRONTEND", (short) 1);
        when(teamRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(team));
        when(teamApplicationRepository.findByIdAndTeamId(2L, 1L)).thenReturn(Optional.of(application));
        when(teamRecruitmentRepository.findByTeamIdAndRoleCode(1L, "FRONTEND")).thenReturn(Optional.of(recruitment));
        when(teamMemberRepository.findByTeamIdAndUserId(1L, 11L)).thenReturn(Optional.of(previousMember));

        teamService.approveApplication(10L, 1L, 2L, "FRONTEND");

        assertEquals(TeamMember.Status.ACTIVE, previousMember.getStatus());
        assertEquals("FRONTEND", previousMember.getRoleCode());
        verify(teamMemberRepository, never()).save(any(TeamMember.class));
    }

    @Test
    void approvalClosesRecruitmentWhenTeamBecomesFull() {
        when(userRepository.findByIdForUpdate(11L)).thenReturn(Optional.of(
                User.createOAuthUser("join@example.com", "지원자", User.OAuthProvider.KAKAO, "join-test")));

        Team team = team(10L);
        ReflectionTestUtils.setField(team, "id", 1L);
        TeamApplication application = TeamApplication.create(1L, 11L, "BACKEND", "지원합니다.");
        ReflectionTestUtils.setField(application, "id", 2L);
        TeamRecruitment recruitment = TeamRecruitment.create(1L, "BACKEND", (short) 4);
        when(teamRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(team));
        when(teamApplicationRepository.findByIdAndTeamId(2L, 1L)).thenReturn(Optional.of(application));
        when(teamRecruitmentRepository.findByTeamIdAndRoleCode(1L, "BACKEND"))
                .thenReturn(Optional.of(recruitment));
        when(teamMemberRepository.countByTeamIdAndStatus(1L, TeamMember.Status.ACTIVE))
                .thenReturn(3L);
        when(teamMemberRepository.save(any(TeamMember.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        teamService.approveApplication(10L, 1L, 2L, "BACKEND");

        assertEquals(Team.Status.CLOSED, team.getStatus());
    }

    @Test
    void approvalRejectsFilledRecruitment() {
        Team team = team(10L);
        ReflectionTestUtils.setField(team, "id", 1L);
        TeamApplication application = TeamApplication.create(1L, 11L, "BACKEND", null);
        when(teamRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(team));
        when(teamApplicationRepository.findByIdAndTeamId(2L, 1L)).thenReturn(Optional.of(application));
        when(teamRecruitmentRepository.findByTeamIdAndRoleCode(1L, "BACKEND"))
                .thenReturn(Optional.of(TeamRecruitment.create(1L, "BACKEND", (short) 1)));
        when(teamMemberRepository.countByTeamIdAndRoleCodeAndStatusAndRole(
                1L, "BACKEND", TeamMember.Status.ACTIVE, TeamMember.Role.MEMBER)).thenReturn(1L);

        assertThrows(ConflictException.class,
                () -> teamService.approveApplication(10L, 1L, 2L, "BACKEND"));
        assertEquals(TeamApplication.Status.PENDING, application.getStatus());
    }

    @Test
    void rejectingInvitationAsApplicationConflictsAndKeepsItPending() {
        Team team = team(10L);
        TeamApplication invitation = TeamApplication.createInvitation(1L, 11L, "BACKEND", null);
        when(teamRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(team));
        when(teamApplicationRepository.findByIdAndTeamId(2L, 1L)).thenReturn(Optional.of(invitation));

        assertThrows(ConflictException.class,
                () -> teamService.rejectApplication(10L, 1L, 2L, null));
        assertEquals(TeamApplication.Status.PENDING, invitation.getStatus());
        verifyNoInteractions(teamNotifier);
    }

    @Test
    void onlyApplicantCanCancelPendingApplication() {
        TeamApplication application = TeamApplication.create(1L, 11L, "BACKEND", null);
        when(teamRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(mock(Team.class)));
        when(teamApplicationRepository.findByIdAndTeamId(2L, 1L)).thenReturn(Optional.of(application));

        assertThrows(IllegalArgumentException.class,
                () -> teamService.cancelApplication(12L, 1L, 2L));
        assertEquals(TeamApplication.Status.PENDING, application.getStatus());

        teamService.cancelApplication(11L, 1L, 2L);
        assertEquals(TeamApplication.Status.CANCELED, application.getStatus());
    }

    @Test
    void cancelingInvitationAsApplicationConflictsAndKeepsItPending() {
        TeamApplication invitation = TeamApplication.createInvitation(1L, 11L, "BACKEND", null);
        when(teamRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(mock(Team.class)));
        when(teamApplicationRepository.findByIdAndTeamId(2L, 1L)).thenReturn(Optional.of(invitation));

        assertThrows(ConflictException.class,
                () -> teamService.cancelApplication(11L, 1L, 2L));
        assertEquals(TeamApplication.Status.PENDING, invitation.getStatus());
    }

    @Test
    void onlyLeaderCanCloseRecruitment() {
        Team team = team(10L);
        when(teamRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(team));

        assertThrows(ForbiddenException.class, () -> teamService.closeRecruitment(11L, 1L));
        assertEquals(Team.Status.RECRUITING, team.getStatus());

        when(teamRepository.findWithCollaborationToolsById(1L)).thenReturn(Optional.of(team));
        when(teamMemberRepository.findAllByTeamIdAndStatus(1L, TeamMember.Status.ACTIVE))
                .thenReturn(List.of());
        when(teamApplicationQuestionRepository.findAllByTeamIdAndStatusOrderByDisplayOrderAsc(
                1L, TeamApplicationQuestion.Status.ACTIVE)).thenReturn(List.of());
        when(teamRecruitmentRepository.findAllWithFilledCount(1L, TeamMember.Status.ACTIVE, TeamMember.Role.MEMBER)).thenReturn(List.of());

        assertEquals(Team.Status.CLOSED, teamService.closeRecruitment(10L, 1L).status());
    }

    private Team team(Long leaderId) {
        User leader = mock(User.class);
        when(leader.getId()).thenReturn(leaderId);
        Competition competition = mock(Competition.class);
        Team team = Team.create(competition, leader, "테스트 팀", null,
                Team.ActivityMode.ONLINE, (short) 4, (short) 1, Team.MeetingPlace.CAMPUS);
        ReflectionTestUtils.setField(team, "id", 1L);
        return team;
    }

    private TeamMemberRepository.TeamMemberCount memberCount(Long teamId, long count) {
        TeamMemberRepository.TeamMemberCount projection = mock(TeamMemberRepository.TeamMemberCount.class);
        when(projection.getTeamId()).thenReturn(teamId);
        when(projection.getMemberCount()).thenReturn(count);
        return projection;
    }

    private void stubLeaderRole() {
        ProfileRole role = mock(ProfileRole.class);
        when(role.getCode()).thenReturn("BACKEND_DEVELOPER");
        when(profileRoleRepository.findAllByCodeIn(List.of("BACKEND_DEVELOPER"))).thenReturn(List.of(role));
    }

    private CreateTeamRequest createRequest(Long competitionId) {
        return new CreateTeamRequest(competitionId, "테스트 팀", null,
                Team.ActivityMode.ONLINE, (short) 4, (short) 1,
                null, List.of(), List.of(), "BACKEND_DEVELOPER", List.of(Team.CollaborationTool.DISCORD));
    }
}
