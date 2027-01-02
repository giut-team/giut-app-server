package com.giut.server.team.service;

import com.giut.server.profile.entity.ProfileRole;
import com.giut.server.notification.entity.Notification;
import com.giut.server.team.dto.request.CreateTeamRequest;
import com.giut.server.team.dto.request.ApplyTeamRequest;
import com.giut.server.team.dto.request.CreateTeamQuestionRequest;
import com.giut.server.team.dto.request.TeamApplicationAnswerRequest;
import com.giut.server.team.dto.request.CreateTeamRecruitmentRequest;
import com.giut.server.team.dto.request.UpdateTeamRequest;
import com.giut.server.team.dto.response.ApproveTeamApplicationResponse;
import com.giut.server.team.dto.response.AppliedTeamResponse;
import com.giut.server.team.dto.response.CreateTeamResponse;
import com.giut.server.team.dto.response.TeamApplicationAnswerResponse;
import com.giut.server.team.dto.response.TeamApplicationListResponse;
import com.giut.server.team.dto.response.TeamApplicationQuestionResponse;
import com.giut.server.team.dto.response.TeamApplicationResponse;
import com.giut.server.team.dto.response.TeamDetailResponse;
import com.giut.server.team.dto.response.TeamInviteJoinResponse;
import com.giut.server.team.dto.response.TeamInviteLinkResponse;
import com.giut.server.team.dto.response.TeamInviteLinkSummaryResponse;
import com.giut.server.team.dto.response.TeamInvitePreviewResponse;
import com.giut.server.team.dto.response.TeamMemberListResponse;
import com.giut.server.team.dto.response.TeamMemberResponse;
import com.giut.server.team.dto.response.TeamRecruitmentResponse;
import com.giut.server.team.dto.response.TeamRecruitmentListResponse;
import com.giut.server.team.dto.response.MyTeamApplicationListResponse;
import com.giut.server.team.dto.response.MyTeamApplicationPageResponse;
import com.giut.server.team.dto.response.MyTeamListResponse;
import com.giut.server.team.dto.response.MyTeamResponse;
import com.giut.server.team.dto.response.TeamPageResponse;
import com.giut.server.team.dto.response.TeamSummaryResponse;
import com.giut.server.competition.entity.Competition;
import com.giut.server.team.entity.Team;
import com.giut.server.team.entity.TeamApplicationAnswer;
import com.giut.server.team.entity.TeamApplicationQuestion;
import com.giut.server.team.entity.TeamApplication;
import com.giut.server.team.entity.TeamInviteLink;
import com.giut.server.team.entity.TeamMember;
import com.giut.server.team.entity.TeamRecruitment;
import com.giut.server.user.entity.User;
import com.giut.server.global.exception.ResourceNotFoundException;
import com.giut.server.global.exception.ForbiddenException;
import com.giut.server.global.exception.ConflictException;
import com.giut.server.global.dto.ScrapPageRequest;
import com.giut.server.competition.repository.CompetitionRepository;
import com.giut.server.team.repository.TeamApplicationAnswerRepository;
import com.giut.server.team.repository.TeamApplicationQuestionRepository;
import com.giut.server.team.repository.TeamApplicationRepository;
import com.giut.server.team.repository.TeamInviteLinkRepository;
import com.giut.server.team.repository.TeamMemberRepository;
import com.giut.server.team.repository.TeamRepository;
import com.giut.server.team.repository.TeamRecruitmentRepository;
import com.giut.server.team.repository.TeamScrapRepository;
import com.giut.server.profile.repository.ProfileRoleRepository;
import com.giut.server.user.repository.UserRepository;
import com.giut.server.user.service.UserBlockService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.IntStream;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class TeamService {

    private static final Duration INVITE_LINK_TTL = Duration.ofHours(24);
    private static final int MAX_ACTIVE_INVITE_LINKS = 10;
    private static final int MAX_INVITE_LINKS_PER_24_HOURS = 30;
    private static final SecureRandom INVITE_LINK_RANDOM = new SecureRandom();

    private final TeamRepository teamRepository;
    private final TeamRecruitmentRepository teamRecruitmentRepository;
    private final TeamScrapRepository teamScrapRepository;
    private final TeamMemberRepository teamMemberRepository;
    private final TeamApplicationRepository teamApplicationRepository;
    private final TeamInviteLinkRepository teamInviteLinkRepository;
    private final TeamInviteLinkUrl teamInviteLinkUrl;
    private final TeamApplicationQuestionRepository teamApplicationQuestionRepository;
    private final TeamApplicationAnswerRepository teamApplicationAnswerRepository;
    private final CompetitionRepository competitionRepository;
    private final UserRepository userRepository;
    private final ProfileRoleRepository profileRoleRepository;
    private final UserBlockService userBlockService;
    private final Clock clock;
    private final TeamNotifier teamNotifier;

    @Transactional(readOnly = true)
    public TeamPageResponse getRecruitingTeams(Long userId, Long competitionId, int page, int size) {
        int normalizedPage = Math.max(page, 0);
        int normalizedSize = size <= 0 ? 10 : Math.min(size, 20);
        if ((long) normalizedPage * normalizedSize > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("요청한 페이지가 너무 큽니다.");
        }
        Page<Team> teams = teamRepository.findAllByCompetition_IdAndCompetition_PublicationStatusNotAndStatus(
                competitionId,
                Competition.PublicationStatus.ARCHIVED,
                Team.Status.RECRUITING,
                PageRequest.of(normalizedPage, normalizedSize, Sort.by(Sort.Direction.DESC, "id"))
        );
        List<Long> teamIds = teams.getContent().stream().map(Team::getId).toList();
        Set<Long> scrappedTeamIds = teamIds.isEmpty()
                ? Set.of()
                : new HashSet<>(teamScrapRepository.findScrappedTeamIds(userId, teamIds));
        Map<Long, Long> memberCountByTeamId = countActiveMembersByTeamId(teamIds);
        List<TeamSummaryResponse> summaries = teams.getContent().stream()
                .map(team -> TeamSummaryResponse.of(
                        team,
                        memberCountByTeamId.getOrDefault(team.getId(), 0L),
                        scrappedTeamIds.contains(team.getId())
                ))
                .toList();
        return new TeamPageResponse(summaries, normalizedPage, normalizedSize,
                teams.getTotalElements(), teams.getTotalPages(), teams.hasNext());
    }

    @Transactional(readOnly = true)
    public TeamPageResponse getMyScrappedTeams(Long userId, ScrapPageRequest request) {
        Page<Team> page = teamScrapRepository.findMyAvailableTeams(userId, Team.Status.ARCHIVED,
                Competition.PublicationStatus.ARCHIVED, PageRequest.of(request.pageOrDefault(), request.sizeOrDefault()));
        Map<Long, Long> memberCounts = countActiveMembersByTeamId(
                page.getContent().stream().map(Team::getId).toList());
        List<TeamSummaryResponse> teams = page.getContent().stream()
                .map(team -> TeamSummaryResponse.of(team, memberCounts.getOrDefault(team.getId(), 0L), true,
                        team.getCompetition().getTitle()))
                .toList();
        return new TeamPageResponse(teams, page.getNumber(), page.getSize(),
                page.getTotalElements(), page.getTotalPages(), page.hasNext());
    }

    @Transactional(readOnly = true)
    public MyTeamListResponse getMyTeams(Long userId) {
        List<TeamMember> memberships = teamMemberRepository.findAllByUserIdAndStatus(
                userId,
                TeamMember.Status.ACTIVE
        );
        if (memberships.isEmpty()) {
            return new MyTeamListResponse(List.of());
        }

        Map<Long, TeamMember> membershipByTeamId = memberships.stream()
                .collect(Collectors.toMap(TeamMember::getTeamId, Function.identity()));
        List<Long> teamIds = memberships.stream()
                .map(TeamMember::getTeamId)
                .toList();
        Map<Long, Long> memberCountByTeamId = countActiveMembersByTeamId(teamIds);

        List<Team> activeTeams = teamRepository.findAllByIdsExcludingStatusOrderByIdDesc(teamIds, Team.Status.ARCHIVED);
        List<Long> ledTeamIds = activeTeams.stream()
                .filter(team -> userId.equals(team.getLeader().getId()))
                .filter(team -> membershipByTeamId.get(team.getId()).getRole() == TeamMember.Role.LEADER)
                .map(Team::getId)
                .toList();
        Map<Long, Long> pendingCountByTeamId = countPendingApplicationsByTeamId(ledTeamIds);
        List<MyTeamResponse> teams = activeTeams.stream()
                .map(team -> MyTeamResponse.of(
                        team,
                        membershipByTeamId.get(team.getId()),
                        memberCountByTeamId.getOrDefault(team.getId(), 0L),
                        pendingCountByTeamId.getOrDefault(team.getId(), 0L)
                ))
                .toList();

        return new MyTeamListResponse(teams);
    }

    private Map<Long, Long> countPendingApplicationsByTeamId(List<Long> teamIds) {
        if (teamIds.isEmpty()) {
            return Map.of();
        }
        return teamApplicationRepository.countByTeamIdsAndTypeAndStatusAndUserStatus(
                        teamIds, TeamApplication.Type.APPLICATION, TeamApplication.Status.PENDING, User.Status.ACTIVE
                ).stream()
                .collect(Collectors.toMap(
                        TeamApplicationRepository.TeamApplicationCount::getTeamId,
                        TeamApplicationRepository.TeamApplicationCount::getApplicationCount
                ));
    }

    private Map<Long, Long> countActiveMembersByTeamId(List<Long> teamIds) {
        if (teamIds.isEmpty()) {
            return Map.of();
        }
        return teamMemberRepository.countByTeamIdsAndStatus(teamIds, TeamMember.Status.ACTIVE).stream()
                .collect(Collectors.toMap(
                        TeamMemberRepository.TeamMemberCount::getTeamId,
                        TeamMemberRepository.TeamMemberCount::getMemberCount
                ));
    }

    @Transactional
    public CreateTeamResponse createTeam(Long leaderUserId, CreateTeamRequest request) {
        User leader = userRepository.findByIdForUpdate(leaderUserId)
                .filter(user -> user.getStatus() == User.Status.ACTIVE)
                .orElseThrow(() -> new ResourceNotFoundException("팀장을 찾을 수 없습니다."));

        Competition competition = competitionRepository.findByIdForUpdate(request.competitionId())
                .filter(found -> found.getPublicationStatus() != Competition.PublicationStatus.ARCHIVED)
                .orElseThrow(() -> new ResourceNotFoundException("대회를 찾을 수 없습니다."));

        validateCompetitionRecruitmentOpen(competition);

        boolean legacyRequest = request.leaderRoleCode() == null
                && request.collaborationTools() == null && request.meetingPlace() != null;
        if (!legacyRequest) {
            validateLeaderRole(request.leaderRoleCode());
        }
        ActivitySettings activity = validateActivitySettings(
                request.activityMode(), request.meetingPlace(), request.collaborationTools(),
                legacyRequest, legacyRequest
        );

        if (teamRepository.existsByCompetition_IdAndLeader_IdAndStatus(
                competition.getId(), leaderUserId, Team.Status.RECRUITING)) {
            throw new ConflictException("이 공모전에 이미 모집 중인 팀이 있습니다.");
        }

        Team newTeam = Team.create(
                competition,
                leader,
                request.name(),
                request.description(),
                request.activityMode(),
                request.maxMemberCount(),
                request.weeklyMeetingCount(),
                activity.meetingPlace()
        );
        newTeam.replaceCollaborationTools(activity.tools());
        Team team = teamRepository.save(newTeam);

        teamMemberRepository.save(TeamMember.createLeader(team.getId(), leader.getId(), request.leaderRoleCode()));

        List<TeamRecruitmentResponse> recruitments = saveRecruitments(
                team.getId(),
                request.recruitments()
        );

        List<TeamApplicationQuestionResponse> applicationQuestions = saveApplicationQuestions(
                team.getId(),
                request.applicationQuestions()
        );

        return CreateTeamResponse.of(team, recruitments, applicationQuestions, request.leaderRoleCode());
    }

    private void validateLeaderRole(String roleCode) {
        if (roleCode == null || roleCode.isBlank()) {
            throw new IllegalArgumentException("팀장의 담당 분야는 필수입니다.");
        }
        if (profileRoleRepository.findAllByCodeIn(List.of(roleCode)).stream()
                .noneMatch(role -> roleCode.equals(role.getCode()))) {
            throw new IllegalArgumentException("존재하지 않는 팀장 담당 분야 코드입니다.");
        }
    }

    private record ActivitySettings(Team.MeetingPlace meetingPlace, Set<Team.CollaborationTool> tools) {}

    private ActivitySettings validateActivitySettings(
            Team.ActivityMode activityMode,
            Team.MeetingPlace meetingPlace,
            List<Team.CollaborationTool> collaborationTools,
            boolean legacyRequest,
            boolean allowMissingTools
    ) {
        List<Team.CollaborationTool> tools = collaborationTools == null ? List.of() : collaborationTools;
        if (activityMode == Team.ActivityMode.ONLINE && meetingPlace != null && !legacyRequest) {
            throw new IllegalArgumentException("온라인 팀에는 회의 장소를 지정할 수 없습니다.");
        }
        if (activityMode != Team.ActivityMode.ONLINE && meetingPlace == null) {
            throw new IllegalArgumentException("오프라인·혼합 팀은 회의 장소가 필수입니다.");
        }
        if (activityMode == Team.ActivityMode.OFFLINE && !tools.isEmpty()) {
            throw new IllegalArgumentException("오프라인 팀에는 협업 도구를 지정할 수 없습니다.");
        }
        if (activityMode != Team.ActivityMode.OFFLINE && tools.isEmpty() && !allowMissingTools) {
            throw new IllegalArgumentException("온라인·혼합 팀은 협업 도구를 1개 이상 선택해야 합니다.");
        }
        Set<Team.CollaborationTool> distinctTools = new HashSet<>(tools);
        if (distinctTools.contains(null) || distinctTools.size() != tools.size()) {
            throw new IllegalArgumentException("협업 도구는 빈 값 없이 한 번씩만 선택할 수 있습니다.");
        }
        return new ActivitySettings(activityMode == Team.ActivityMode.ONLINE ? null : meetingPlace, distinctTools);
    }

    private void validateCompetitionRecruitmentOpen(Competition competition) {
        Instant applicationEndAt = competition.getApplicationEndAt();
        if (applicationEndAt != null && !applicationEndAt.isAfter(clock.instant())) {
            throw new ConflictException("모집이 마감된 공모전에는 팀을 생성할 수 없습니다.");
        }
    }

    @Transactional
    public TeamDetailResponse updateTeam(Long leaderUserId, Long teamId, UpdateTeamRequest request) {
        Team team = findTeamForUpdate(teamId);
        validateTeamLeader(team, leaderUserId);

        long activeMemberCount = teamMemberRepository.countByTeamIdAndStatus(
                teamId, TeamMember.Status.ACTIVE
        );
        if (activeMemberCount > request.maxMemberCount()) {
            throw new ConflictException("최대 팀원 수를 현재 팀원 수보다 작게 설정할 수 없습니다.");
        }

        // Older clients always sent a place and had no field for collaboration tools.
        boolean legacyRequest = request.collaborationTools() == null && request.meetingPlace() != null;
        boolean preserveTools = request.collaborationTools() == null
                && (legacyRequest || request.activityMode() == team.getActivityMode());
        List<Team.CollaborationTool> tools = preserveTools && request.activityMode() != Team.ActivityMode.OFFLINE
                ? team.collaborationToolCodes() : request.collaborationTools();
        ActivitySettings activity = validateActivitySettings(
                request.activityMode(), request.meetingPlace(), tools, legacyRequest, preserveTools
        );
        if (request.leaderRoleCode() != null) {
            validateLeaderRole(request.leaderRoleCode());
            TeamMember leaderMembership = teamMemberRepository.findByTeamIdAndUserId(teamId, leaderUserId)
                    .filter(member -> member.getRole() == TeamMember.Role.LEADER
                            && member.getStatus() == TeamMember.Status.ACTIVE)
                    .orElseThrow(() -> new ConflictException("활성 팀장 정보를 찾을 수 없습니다."));
            leaderMembership.updateRoleCode(request.leaderRoleCode());
        }
        team.updateInfo(
                request.name(),
                request.description(),
                request.activityMode(),
                request.maxMemberCount(),
                request.weeklyMeetingCount(),
                activity.meetingPlace()
        );
        team.replaceCollaborationTools(activity.tools());
        if (team.getStatus() == Team.Status.RECRUITING
                && activeMemberCount >= request.maxMemberCount()) {
            team.closeRecruitment();
        }

        return getTeamDetail(teamId, leaderUserId);
    }

    @Transactional
    public void deleteTeam(Long leaderUserId, Long teamId) {
        Team team = findTeamForUpdate(teamId);
        validateTeamLeader(team, leaderUserId);

        if (team.getParticipationConfirmedAt() != null
                && teamMemberRepository.countByTeamIdAndStatus(teamId, TeamMember.Status.ACTIVE) > 1) {
            throw new ConflictException("다른 팀원이 있는 참가 확정 팀은 삭제할 수 없습니다.");
        }
        team.archive();
        List<TeamApplication> pending = findPendingRequests(teamId);
        teamNotifier.notifyDeleted(team, findMembersExceptLeader(teamId), pending);
        pending.forEach(TeamApplication::cancel);
    }

    @Transactional
    public TeamDetailResponse confirmParticipation(Long leaderUserId, Long teamId) {
        Team team = findTeamForUpdate(teamId);
        validateTeamLeader(team, leaderUserId);
        requireCompetitionAvailableForRecruitment(team);
        boolean firstConfirmation = team.getParticipationConfirmedAt() == null;
        team.confirmParticipation(clock.instant());
        List<TeamApplication> pending = findPendingRequests(teamId);
        if (firstConfirmation) {
            teamNotifier.notifyConfirmed(team, findMembersExceptLeader(teamId), pending);
        }
        pending.forEach(TeamApplication::cancel);
        return getTeamDetail(teamId, leaderUserId);
    }

    private List<TeamApplication> findPendingRequests(Long teamId) {
        return teamApplicationRepository.findAllByTeamIdAndStatus(teamId, TeamApplication.Status.PENDING);
    }

    private List<TeamMember> findMembersExceptLeader(Long teamId) {
        return teamMemberRepository.findAllByTeamIdAndStatus(teamId, TeamMember.Status.ACTIVE).stream()
                .filter(member -> member.getRole() != TeamMember.Role.LEADER)
                .toList();
    }

    @Transactional
    public void transferLeadership(Long leaderUserId, Long teamId, Long newLeaderUserId) {
        if (leaderUserId.equals(newLeaderUserId)) {
            throw new IllegalArgumentException("본인에게 팀장을 위임할 수 없습니다.");
        }
        // 지원·승인·차단과 같은 순서로 팀을 먼저 잠근다.
        Team team = findTeamForUpdate(teamId);
        User newLeader = userRepository.findByIdForUpdate(newLeaderUserId)
                .filter(user -> user.getStatus() == User.Status.ACTIVE)
                .orElseThrow(() -> new ResourceNotFoundException("활성 사용자를 찾을 수 없습니다."));
        validateTeamLeader(team, leaderUserId);
        if (team.getParticipationConfirmedAt() == null) {
            throw new ConflictException("참가 확정된 팀에서만 팀장을 위임할 수 있습니다.");
        }
        TeamMember current = teamMemberRepository.findByTeamIdAndUserId(teamId, leaderUserId)
                .filter(member -> member.getStatus() == TeamMember.Status.ACTIVE
                        && member.getRole() == TeamMember.Role.LEADER)
                .orElseThrow(() -> new ConflictException("활성 팀장 정보를 찾을 수 없습니다."));
        TeamMember successor = teamMemberRepository.findByTeamIdAndUserId(teamId, newLeaderUserId)
                .filter(member -> member.getStatus() == TeamMember.Status.ACTIVE
                        && member.getRole() == TeamMember.Role.MEMBER)
                .orElseThrow(() -> new ConflictException("활성 팀원에게만 팀장을 위임할 수 있습니다."));
        current.transferRole(TeamMember.Role.MEMBER);
        successor.transferRole(TeamMember.Role.LEADER);
        team.transferLeadership(newLeader);
        teamNotifier.notifyNewLeader(team);
    }

    @Transactional
    public void leaveTeam(Long userId, Long teamId) {
        Team team = findTeamForUpdate(teamId);
        TeamMember member = teamMemberRepository.findByTeamIdAndUserId(team.getId(), userId)
                .filter(found -> found.getStatus() == TeamMember.Status.ACTIVE)
                .orElseThrow(() -> new ResourceNotFoundException("활성 팀원 정보를 찾을 수 없습니다."));
        if (member.getRole() == TeamMember.Role.LEADER) {
            throw new ConflictException("팀장은 탈퇴할 수 없습니다.");
        }
        if (team.getParticipationConfirmedAt() != null) {
            throw new ConflictException("참가가 확정된 팀에서는 탈퇴할 수 없습니다.");
        }
        member.leave();
    }

    @Transactional(readOnly = true)
    public TeamDetailResponse getTeamDetail(Long teamId, Long userId) {
        Team team = teamRepository.findWithCollaborationToolsById(teamId)
                .map(this::requireAvailableTeam)
                .orElseThrow(() -> new ResourceNotFoundException("팀을 찾을 수 없습니다."));
        requireTeamVisibleToUser(team, userId);
        List<TeamMember> activeMembers = teamMemberRepository.findAllByTeamIdAndStatus(
                teamId,
                TeamMember.Status.ACTIVE
        );
        List<TeamApplicationQuestionResponse> applicationQuestions = findActiveQuestions(teamId).stream()
                .map(TeamApplicationQuestionResponse::from)
                .toList();
        String leaderRoleCode = activeMembers.stream()
                .filter(member -> member.getRole() == TeamMember.Role.LEADER)
                .findFirst()
                .map(TeamMember::getRoleCode)
                .orElse(null);

        return new TeamDetailResponse(
                team.getId(),
                team.getCompetition().getId(),
                team.getLeader().getId(),
                team.getName(),
                team.getDescription(),
                team.getActivityMode(),
                team.getMaxMemberCount(),
                activeMembers.size(),
                team.getWeeklyMeetingCount(),
                team.getActivityMode() == Team.ActivityMode.ONLINE ? null : team.getMeetingPlace(),
                findRecruitmentResponses(teamId),
                team.getStatus(),
                team.getCreatedAt(),
                team.getParticipationConfirmedAt(),
                applicationQuestions,
                teamScrapRepository.existsByUser_IdAndTeam_Id(userId, teamId),
                leaderRoleCode,
                team.collaborationToolCodes()
        );
    }

    @Transactional(readOnly = true)
    public TeamMemberListResponse getTeamMembers(Long teamId, Long userId) {
        requireTeamVisibleToUser(findTeamWithCompetition(teamId), userId);

        List<TeamMemberResponse> members = teamMemberRepository
                .findMemberDetails(teamId, TeamMember.Status.ACTIVE, User.Status.ACTIVE)
                .stream()
                .map(teamMember -> new TeamMemberResponse(
                        teamMember.getTeamMemberId(),
                        teamMember.getUserId(),
                        teamMember.getNickname(),
                        teamMember.getRole(),
                        teamMember.getRoleCode(),
                        teamMember.getStatus(),
                        teamMember.getJoinedAt(),
                        teamMember.getRoleName(),
                        teamMember.getPrimaryRole(),
                        teamMember.getPrimaryRole() == null ? null : teamMember.getPrimaryRole().getDisplayName()
                ))
                .toList();

        return new TeamMemberListResponse(teamId, members);
    }

    @Transactional(readOnly = true)
    public TeamRecruitmentListResponse getTeamRecruitments(Long teamId, Long userId) {
        requireTeamVisibleToUser(findTeamWithCompetition(teamId), userId);
        return new TeamRecruitmentListResponse(teamId, findRecruitmentResponses(teamId));
    }

    private List<TeamRecruitmentResponse> findRecruitmentResponses(Long teamId) {
        return teamRecruitmentRepository
                .findAllWithFilledCount(teamId, TeamMember.Status.ACTIVE, TeamMember.Role.MEMBER)
                .stream()
                .map(recruitment -> new TeamRecruitmentResponse(
                        recruitment.getRecruitmentId(), recruitment.getRoleCode(),
                        recruitment.getRequiredCount(), recruitment.getFilledCount()
                ))
                .toList();
    }

    @Transactional
    public TeamApplicationResponse applyTeam(Long userId, Long teamId, ApplyTeamRequest request) {
        // 잠금을 기다리는 동안 저장된 차단도 보이도록 다른 조회보다 먼저 팀을 잠근다.
        Team team = findTeamForUpdate(teamId);
        User user = findActiveUser(userId, "신청자를 찾을 수 없습니다.");

        requireCompetitionAvailableForRecruitment(team);
        if (team.getStatus() != Team.Status.RECRUITING) {
            throw new ConflictException("모집 중인 팀에만 참가 신청할 수 있습니다.");
        }

        if (team.getLeader().getId().equals(user.getId())) {
            throw new IllegalArgumentException("팀장은 자신의 팀에 참가 신청할 수 없습니다.");
        }
        userBlockService.requireCanInteract(team.getLeader().getId(), userId);

        if (teamMemberRepository.existsByTeamIdAndUserIdAndStatus(teamId, user.getId(), TeamMember.Status.ACTIVE)) {
            throw new ConflictException("이미 참여 중인 팀입니다.");
        }

        if (teamApplicationRepository.existsByTeamIdAndUserIdAndStatus(teamId, user.getId(), TeamApplication.Status.PENDING)) {
            throw new ConflictException("이미 승인 대기 중인 참가 신청이 있습니다.");
        }

        if (teamApplicationRepository.existsByTeamIdAndUserIdAndTypeAndStatusAndDecidedAtAfter(
                teamId, userId, TeamApplication.Type.APPLICATION, TeamApplication.Status.REJECTED,
                clock.instant().minus(Duration.ofHours(24)))) {
            throw new ConflictException("지원이 거절된 시각부터 24시간이 지나야 같은 팀에 다시 지원할 수 있습니다.");
        }

        TeamRecruitment recruitment = findRecruitment(teamId, request.roleCode());
        if (countFilledRecruitment(recruitment) >= recruitment.getRequiredCount()) {
            throw new IllegalArgumentException("해당 모집 분야의 정원이 마감되었습니다.");
        }

        TeamApplication application = teamApplicationRepository.save(
                TeamApplication.create(team.getId(), user.getId(), request.roleCode(), request.message(),
                        request.weeklyAvailableHours(), request.meetingTimeSlots(), request.meetingAvailability())
        );

        List<TeamApplicationQuestion> questions = findActiveQuestions(team.getId());
        List<TeamApplicationAnswer> answers = saveApplicationAnswers(application.getId(), questions, request.answers());

        teamNotifier.notifyRequest(team.getLeader().getId(), Notification.Type.TEAM_APPLICATION_RECEIVED, team, application);
        return TeamApplicationResponse.of(application, toAnswerResponses(questions, answers));
    }

    @Transactional
    public ApproveTeamApplicationResponse approveApplication(
            Long leaderUserId,
            Long teamId,
            Long applicationId,
            String roleCode
    ) {
        Team team = findTeamForUpdate(teamId);
        validateTeamLeader(team, leaderUserId);

        TeamApplication application =
                findPendingApplication(teamId, applicationId);

        if (application.getType() != TeamApplication.Type.APPLICATION) {
            throw new ConflictException("참가 신청이 아닙니다.");
        }

        ApproveTeamApplicationResponse result = registerTeamMember(team, application, roleCode);
        teamNotifier.notifyRequest(application.getUserId(), Notification.Type.TEAM_APPLICATION_ACCEPTED, team, application);
        return result;
    }

    @Transactional
    public TeamApplicationResponse rejectApplication(
            Long leaderUserId, Long teamId, Long applicationId, String reason
    ) {
        Team team = findTeamForUpdate(teamId);
        validateTeamLeader(team, leaderUserId);

        TeamApplication application = findPendingApplication(teamId, applicationId);

        if (application.getType() != TeamApplication.Type.APPLICATION) {
            throw new ConflictException("참가 신청이 아닙니다.");
        }

        application.reject(reason, clock.instant());
        teamNotifier.notifyRequest(application.getUserId(), Notification.Type.TEAM_APPLICATION_REJECTED, team, application);
        return TeamApplicationResponse.of(application, findAnswerResponses(application));
    }

    @Transactional(readOnly = true)
    public TeamApplicationListResponse getPendingApplications(Long leaderUserId, Long teamId) {
        Team team = findTeam(teamId);
        validateTeamLeader(team, leaderUserId);

        List<TeamApplicationRepository.PendingApplicationDetails> applications =
                teamApplicationRepository.findPendingApplicationDetails(
                        teamId, TeamApplication.Type.APPLICATION, TeamApplication.Status.PENDING, User.Status.ACTIVE
                );
        Map<Long, List<TeamApplicationAnswer>> answersByApplicationId = findAnswersByApplicationId(
                applications.stream().map(details -> details.getApplication().getId()).toList()
        );
        List<TeamApplicationQuestion> questions = applications.isEmpty() ? List.of() : findActiveQuestions(teamId);
        List<TeamApplicationResponse> responses = applications.stream()
                .map(details -> TeamApplicationResponse.of(
                        details.getApplication(),
                        toAnswerResponses(
                                questions,
                                answersByApplicationId.getOrDefault(details.getApplication().getId(), List.of())
                        ),
                        null,
                        details.getApplicantNickname()
                ))
                .toList();

        return new TeamApplicationListResponse(teamId, responses);
    }

    @Transactional(readOnly = true)
    public MyTeamApplicationListResponse getMyApplications(Long userId) {
        return getMyApplicationHistory(userId, TeamApplication.Type.APPLICATION);
    }

    @Transactional(readOnly = true)
    public MyTeamApplicationListResponse getMyInvitations(Long userId) {
        return getMyApplicationHistory(userId, TeamApplication.Type.INVITATION);
    }

    private MyTeamApplicationListResponse getMyApplicationHistory(Long userId, TeamApplication.Type type) {
        List<TeamApplication> applications =
                teamApplicationRepository.findAllByUserIdAndTypeOrderByAppliedAtDesc(userId, type);
        return new MyTeamApplicationListResponse(toMyApplicationResponses(applications));
    }

    @Transactional(readOnly = true)
    public MyTeamApplicationPageResponse getMyApplicationPage(
            Long userId, TeamApplication.Type type, int size, Instant cursorAt, Long cursorId) {
        if (size < 1 || size > 100) {
            throw new IllegalArgumentException("size는 1 이상 100 이하여야 합니다.");
        }
        if ((cursorAt == null) != (cursorId == null) || (cursorId != null && cursorId <= 0)) {
            throw new IllegalArgumentException("cursorAt과 양수 cursorId를 함께 전달해야 합니다.");
        }
        List<TeamApplication> fetched = teamApplicationRepository.findHistoryPage(
                userId, type, cursorAt, cursorId, PageRequest.of(0, size + 1));
        boolean hasNext = fetched.size() > size;
        List<TeamApplication> page = hasNext ? fetched.subList(0, size) : fetched;
        TeamApplication last = hasNext ? page.get(page.size() - 1) : null;
        return new MyTeamApplicationPageResponse(
                toMyApplicationResponses(page), hasNext,
                last == null ? null : last.getAppliedAt(), last == null ? null : last.getId());
    }

    private List<TeamApplicationResponse> toMyApplicationResponses(List<TeamApplication> applications) {
        if (applications.isEmpty()) {
            return List.of();
        }
        List<Long> teamIds = applications.stream().map(TeamApplication::getTeamId).distinct().toList();
        Map<Long, Long> memberCountByTeamId = countActiveMembersByTeamId(teamIds);
        Map<Long, AppliedTeamResponse> appliedTeamById = teamRepository.findAllWithCompetitionByIdIn(teamIds).stream()
                .collect(Collectors.toMap(Team::getId,
                        team -> AppliedTeamResponse.of(team, memberCountByTeamId.getOrDefault(team.getId(), 0L))));
        Map<Long, List<TeamApplicationQuestion>> questionsByTeamId = teamApplicationQuestionRepository
                .findAllByTeamIdInAndStatus(teamIds, TeamApplicationQuestion.Status.ACTIVE)
                .stream()
                .collect(Collectors.groupingBy(TeamApplicationQuestion::getTeamId));
        Map<Long, List<TeamApplicationAnswer>> answersByApplicationId =
                findAnswersByApplicationId(applications.stream().map(TeamApplication::getId).toList());

        List<TeamApplicationResponse> responses = applications.stream()
                .map(application -> TeamApplicationResponse.of(
                        application,
                        toAnswerResponses(
                                questionsByTeamId.getOrDefault(application.getTeamId(), List.of()),
                                answersByApplicationId.getOrDefault(application.getId(), List.of())
                        ),
                        appliedTeamById.get(application.getTeamId()),
                        null
                ))
                .toList();
        return responses;
    }

    private Map<Long, List<TeamApplicationAnswer>> findAnswersByApplicationId(List<Long> applicationIds) {
        if (applicationIds.isEmpty()) {
            return Map.of();
        }
        return teamApplicationAnswerRepository.findAllByApplicationIdIn(applicationIds).stream()
                .collect(Collectors.groupingBy(TeamApplicationAnswer::getApplicationId));
    }

    @Transactional
    public void cancelApplication(Long userId, Long teamId, Long applicationId) {
        findTeamForUpdate(teamId);
        TeamApplication application = findPendingApplication(teamId, applicationId);

        if (application.getType() != TeamApplication.Type.APPLICATION) {
            throw new ConflictException("참가 신청이 아닙니다.");
        }

        if (!application.getUserId().equals(userId)) {
            throw new IllegalArgumentException("본인의 참가 신청만 취소할 수 있습니다.");
        }
        application.cancel();
    }

    @Transactional
    public TeamDetailResponse closeRecruitment(Long leaderUserId, Long teamId) {
        Team team = findTeamForUpdate(teamId);
        validateTeamLeader(team, leaderUserId);
        if (team.getStatus() != Team.Status.RECRUITING) {
            throw new IllegalArgumentException("모집 중인 팀만 마감할 수 있습니다.");
        }
        team.closeRecruitment();
        return getTeamDetail(teamId, leaderUserId);
    }

    @Transactional
    public TeamApplicationResponse inviteUser(
            Long leaderUserId,
            Long teamId,
            Long inviteeUserId,
            String roleCode,
            String message) {

        Team team = findTeamForUpdate(teamId);

        validateTeamLeader(team, leaderUserId);
        requireCompetitionAvailableForRecruitment(team);

        if(team.getStatus() != Team.Status.RECRUITING) {
            throw new ConflictException("모집 중인 팀만 제안할 수 있습니다.");
        }

        User user = findActiveUser(inviteeUserId, "사용자를 찾을 수 없습니다.");

        if(leaderUserId.equals(user.getId())) {
            throw new IllegalArgumentException("자기 자신에게 제안할 수 없습니다.");
        }
        userBlockService.requireCanInteract(leaderUserId, inviteeUserId);

        if (teamMemberRepository.existsByTeamIdAndUserIdAndStatus(teamId, inviteeUserId, TeamMember.Status.ACTIVE)) {
            throw new ConflictException("이미 팀원인 사용자입니다.");
        }

        if (teamApplicationRepository.existsByTeamIdAndUserIdAndStatus(
                teamId, inviteeUserId, TeamApplication.Status.PENDING)) {
            throw new ConflictException("이미 대기 중인 요청이 있습니다.");
        }

        TeamRecruitment recruitment = findRecruitment(teamId, roleCode);

        if (countFilledRecruitment(recruitment) >= recruitment.getRequiredCount()) {
            throw new ConflictException("해당 모집 분야가 마감되었습니다.");
        }

        TeamApplication invitation = TeamApplication.createInvitation(
                teamId, inviteeUserId, roleCode, message
        );

        teamApplicationRepository.save(invitation);
        teamNotifier.notifyRequest(inviteeUserId, Notification.Type.TEAM_INVITED, team, invitation);
        return TeamApplicationResponse.of(invitation, List.of());
    }

    @Transactional
    public TeamInviteLinkResponse createInviteLink(Long userId, Long teamId, String roleCode) {
        Team team = findTeamForUpdate(teamId);
        validateTeamLeader(team, userId);
        requireRecruiting(team);
        TeamRecruitment recruitment = findRecruitment(teamId, roleCode);
        validateJoinCapacity(team, recruitment);

        Instant now = clock.instant();
        if (teamInviteLinkRepository.countByTeamIdAndExpiresAtAfterAndUsedAtIsNullAndRevokedAtIsNull(teamId, now)
                >= MAX_ACTIVE_INVITE_LINKS) {
            throw new ConflictException("팀당 활성 초대 링크는 최대 10개까지 발급할 수 있습니다.");
        }
        if (teamInviteLinkRepository.countByTeamIdAndExpiresAtAfter(teamId, now) >= MAX_INVITE_LINKS_PER_24_HOURS) {
            throw new ConflictException("팀당 최근 24시간 동안 초대 링크는 최대 30개까지 발급할 수 있습니다.");
        }

        byte[] randomBytes = new byte[32];
        INVITE_LINK_RANDOM.nextBytes(randomBytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes);
        String inviteUrl = teamInviteLinkUrl.build(teamId, token);
        Instant expiresAt = now.plus(INVITE_LINK_TTL);
        TeamInviteLink link = teamInviteLinkRepository.save(
                TeamInviteLink.create(teamId, recruitment.getRoleCode(), hashInviteToken(token), expiresAt)
        );
        return new TeamInviteLinkResponse(link.getId(), link.getRoleCode(), link.getExpiresAt(), inviteUrl);
    }

    @Transactional(readOnly = true)
    public List<TeamInviteLinkSummaryResponse> getActiveInviteLinks(Long userId, Long teamId) {
        Team team = findTeam(teamId);
        validateTeamLeader(team, userId);
        return teamInviteLinkRepository
                .findAllByTeamIdAndExpiresAtAfterAndUsedAtIsNullAndRevokedAtIsNullOrderByIdDesc(teamId, clock.instant())
                .stream()
                .map(link -> new TeamInviteLinkSummaryResponse(link.getId(), link.getRoleCode(), link.getExpiresAt()))
                .toList();
    }

    @Transactional(readOnly = true)
    public TeamInvitePreviewResponse previewInviteLink(Long userId, Long teamId, String token) {
        Team team = findTeam(teamId);
        requireCompetitionAvailableForRecruitment(team);
        TeamInviteLink link = findUsableInviteLink(teamId, token, clock.instant());
        boolean joinable = team.getStatus() == Team.Status.RECRUITING
                && !hasBlockingInviteMembership(teamId, userId)
                && !userBlockService.isBlockedBetween(team.getLeader().getId(), userId)
                && !isTeamFull(team, teamMemberRepository.countByTeamIdAndStatus(teamId, TeamMember.Status.ACTIVE))
                && teamRecruitmentRepository.findByTeamIdAndRoleCode(teamId, link.getRoleCode())
                        .filter(recruitment -> !isRecruitmentFull(recruitment))
                        .isPresent();
        return new TeamInvitePreviewResponse(teamId, team.getName(), link.getRoleCode(), link.getExpiresAt(), joinable);
    }

    @Transactional
    public TeamInviteJoinResponse joinViaInviteLink(Long userId, Long teamId, String token) {
        // Use the same team lock as application approval and direct invitations.
        Team team = findTeamForUpdate(teamId);
        requireCompetitionAvailableForRecruitment(team);
        Instant now = clock.instant();
        TeamInviteLink link = findUsableInviteLink(teamId, token, now);
        requireRecruiting(team);
        TeamRecruitment recruitment = findRecruitment(teamId, link.getRoleCode());
        findActiveUser(userId, "사용자를 찾을 수 없습니다.");
        if (hasBlockingInviteMembership(teamId, userId)) {
            throw new ConflictException("이미 이 팀에 참여한 이력이 있습니다.");
        }
        userBlockService.requireCanInteract(team.getLeader().getId(), userId);
        long activeMemberCount = validateJoinCapacity(team, recruitment);
        TeamMember member = addMember(team, userId, link.getRoleCode(), activeMemberCount);
        link.use(now);
        if (team.getStatus() == Team.Status.CLOSED) {
            teamNotifier.notifyFull(team);
        } else {
            teamNotifier.notifyMemberJoined(team);
        }
        return new TeamInviteJoinResponse(teamId, member.getId(), link.getRoleCode());
    }

    private boolean hasBlockingInviteMembership(Long teamId, Long userId) {
        return teamMemberRepository.findByTeamIdAndUserId(teamId, userId)
                .filter(member -> member.getStatus() != TeamMember.Status.LEFT)
                .isPresent();
    }

    @Transactional
    public void revokeInviteLink(Long userId, Long teamId, Long inviteLinkId) {
        Team team = findTeamForUpdate(teamId);
        validateTeamLeader(team, userId);
        TeamInviteLink link = teamInviteLinkRepository.findByIdAndTeamId(inviteLinkId, teamId)
                .orElseThrow(() -> new ResourceNotFoundException("팀 초대 링크를 찾을 수 없습니다."));
        Instant now = clock.instant();
        if (link.isUsableAt(now)) {
            link.revoke(now);
        }
    }

    private TeamInviteLink findUsableInviteLink(Long teamId, String token, Instant now) {
        TeamInviteLink link = teamInviteLinkRepository.findByTeamIdAndTokenHash(teamId, hashInviteToken(token))
                .orElseThrow(() -> new ResourceNotFoundException("팀 초대 링크를 찾을 수 없습니다."));
        if (!link.isUsableAt(now)) {
            throw new ConflictException("만료, 폐기 또는 사용 완료된 팀 초대 링크입니다.");
        }
        return link;
    }

    private String hashInviteToken(String token) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256을 사용할 수 없습니다.", e);
        }
    }

    private ApproveTeamApplicationResponse registerTeamMember(
            Team team,
            TeamApplication application,
            String roleCode
    ) {
        Long teamId = team.getId();

        requireRecruiting(team);
        // 차단하면 대기 중인 요청을 취소하지만, 이 기능이 생기기 전에 차단한 사이의 요청은 남아 있을 수 있다.
        userBlockService.requireCanInteract(team.getLeader().getId(), application.getUserId());
        TeamRecruitment recruitment = findRecruitment(teamId, roleCode);

        if (teamMemberRepository.existsByTeamIdAndUserIdAndStatus(
                teamId, application.getUserId(), TeamMember.Status.ACTIVE)) {
            throw new ConflictException("이미 참여 중인 사용자입니다.");
        }

        long activeMemberCount = validateJoinCapacity(team, recruitment);
        application.approve(roleCode);
        TeamMember member = addMember(team, application.getUserId(), roleCode, activeMemberCount);

        return new ApproveTeamApplicationResponse(
                application.getId(),
                teamId,
                application.getUserId(),
                application.getStatus(),
                roleCode,
                member.getId()
        );
    }

    private Team findTeamWithCompetition(Long teamId) {
        return teamRepository.findWithCompetitionById(teamId)
                .map(this::requireAvailableTeam)
                .orElseThrow(() -> new ResourceNotFoundException("팀을 찾을 수 없습니다."));
    }

    private void requireTeamVisibleToUser(Team team, Long userId) {
        if (isCompetitionArchived(team)
                && !teamMemberRepository.existsByTeamIdAndUserIdAndStatus(team.getId(), userId, TeamMember.Status.ACTIVE)) {
            throw new ResourceNotFoundException("팀을 찾을 수 없습니다.");
        }
    }

    private boolean isCompetitionArchived(Team team) {
        return team.getCompetition().getPublicationStatus() == Competition.PublicationStatus.ARCHIVED;
    }

    private void requireCompetitionAvailableForRecruitment(Team team) {
        if (isCompetitionArchived(team)) {
            throw new ResourceNotFoundException("팀을 찾을 수 없습니다.");
        }
    }

    private void requireRecruiting(Team team) {
        requireCompetitionAvailableForRecruitment(team);
        if (team.getStatus() != Team.Status.RECRUITING) {
            throw new ConflictException("모집 중인 팀이 아닙니다.");
        }
    }

    private long validateJoinCapacity(Team team, TeamRecruitment recruitment) {
        long activeMemberCount = teamMemberRepository
                .countByTeamIdAndStatus(team.getId(), TeamMember.Status.ACTIVE);

        if (isTeamFull(team, activeMemberCount)) {
            throw new ConflictException("팀 정원이 마감되었습니다.");
        }

        if (isRecruitmentFull(recruitment)) {
            throw new ConflictException("모집 분야 정원이 마감되었습니다.");
        }

        return activeMemberCount;
    }

    private boolean isTeamFull(Team team, long activeMemberCount) {
        return team.getMaxMemberCount() != null && activeMemberCount >= team.getMaxMemberCount();
    }

    private boolean isRecruitmentFull(TeamRecruitment recruitment) {
        return countFilledRecruitment(recruitment) >= recruitment.getRequiredCount();
    }

    private TeamMember addMember(Team team, Long userId, String roleCode, long activeMemberCount) {
        userRepository.findByIdForUpdate(userId)
                .filter(user -> user.getStatus() == User.Status.ACTIVE)
                .orElseThrow(() -> new ResourceNotFoundException("활성 사용자를 찾을 수 없습니다."));
        TeamMember member = teamMemberRepository.findByTeamIdAndUserId(team.getId(), userId)
                .map(existing -> {
                    if (existing.getStatus() != TeamMember.Status.LEFT) {
                        throw new ConflictException("이미 팀 참여 이력이 있어 합류할 수 없습니다.");
                    }
                    existing.rejoin(roleCode);
                    return existing;
                })
                .orElseGet(() -> teamMemberRepository.save(TeamMember.createMember(team.getId(), userId, roleCode)));

        if (team.getMaxMemberCount() != null
                && activeMemberCount + 1 >= team.getMaxMemberCount()) {
            team.closeRecruitment();
        }

        return member;
    }

    @Transactional
    public ApproveTeamApplicationResponse acceptInvitation(
            Long userId,
            Long teamId,
            Long invitationId
    ) {
        Team team = findTeamForUpdate(teamId);

        TeamApplication invitation =
                findPendingApplication(teamId, invitationId);

        if(invitation.getType() != TeamApplication.Type.INVITATION) {
            throw new ConflictException("팀 합류 제안이 아닙니다.");
        }

        if (!invitation.getUserId().equals(userId)) {
            throw new ForbiddenException("본인에게 온 제안만 수락할 수 있습니다.");
        }

        ApproveTeamApplicationResponse result = registerTeamMember(team, invitation, invitation.getRoleCode());
        if (team.getStatus() == Team.Status.CLOSED) {
            teamNotifier.notifyFull(team);
        } else {
            teamNotifier.notifyRequest(
                    team.getLeader().getId(), Notification.Type.TEAM_INVITATION_ACCEPTED, team, invitation);
        }
        return result;
    }

    @Transactional
    public TeamApplicationResponse rejectInvitation(
            Long userId,
            Long teamId,
            Long invitationId
    ) {
        Team team = findTeamForUpdate(teamId);

        TeamApplication invitation =
                findPendingApplication(teamId, invitationId);

        if (invitation.getType() != TeamApplication.Type.INVITATION) {
            throw new ConflictException("팀 합류 제안이 아닙니다.");
        }

        if (!invitation.getUserId().equals(userId)) {
            throw new ForbiddenException("본인에게 온 제안만 거절할 수 있습니다.");
        }

        invitation.reject(null);
        teamNotifier.notifyRequest(team.getLeader().getId(), Notification.Type.TEAM_INVITATION_REJECTED, team, invitation);
        return TeamApplicationResponse.of(invitation, List.of());
    }

    @Transactional(readOnly = true)
    public TeamApplicationListResponse getSentInvitations(
            Long leaderUserId,
            Long teamId
    ) {
        Team team = findTeam(teamId);

        validateTeamLeader(team, leaderUserId);

        List<TeamApplicationResponse> invitations =
                teamApplicationRepository
                        .findAllByTeamIdAndTypeOrderByAppliedAtDesc(
                                teamId,
                                TeamApplication.Type.INVITATION
                        )
                        .stream()
                        .map(invitation -> TeamApplicationResponse.of(
                                invitation,
                                findAnswerResponses(invitation)
                        ))
                        .toList();

        return new TeamApplicationListResponse(teamId, invitations);
    }

    private User findActiveUser(Long userId, String notFoundMessage) {
        return userRepository.findById(userId)
                .filter(user -> user.getStatus() == User.Status.ACTIVE)
                .orElseThrow(() -> new ResourceNotFoundException(notFoundMessage));
    }

    private Team findTeam(Long teamId) {
        Team team = teamRepository.findById(teamId)
                .orElseThrow(() -> new ResourceNotFoundException("팀을 찾을 수 없습니다."));
        return requireAvailableTeam(team);
    }

    private Team findTeamForUpdate(Long teamId) {
        Team team = teamRepository.findByIdForUpdate(teamId)
                .orElseThrow(() -> new ResourceNotFoundException("팀을 찾을 수 없습니다."));
        return requireAvailableTeam(team);
    }

    private Team requireAvailableTeam(Team team) {
        if (team.getStatus() == Team.Status.ARCHIVED) {
            throw new ResourceNotFoundException("팀을 찾을 수 없습니다.");
        }
        return team;
    }

    private TeamRecruitment findRecruitment(Long teamId, String roleCode) {
        return teamRecruitmentRepository.findByTeamIdAndRoleCode(teamId, roleCode)
                .orElseThrow(() -> new IllegalArgumentException("해당 팀의 모집 분야가 아닙니다."));
    }

    private long countFilledRecruitment(TeamRecruitment recruitment) {
        return teamMemberRepository.countByTeamIdAndRoleCodeAndStatusAndRole(
                recruitment.getTeamId(), recruitment.getRoleCode(), TeamMember.Status.ACTIVE, TeamMember.Role.MEMBER
        );
    }

    private TeamApplication findPendingApplication(Long teamId, Long applicationId) {
        return teamApplicationRepository.findByIdAndTeamId(applicationId, teamId)
                .filter(application -> application.getStatus() == TeamApplication.Status.PENDING)
                .orElseThrow(() -> new ResourceNotFoundException("승인 대기 중인 참가 신청을 찾을 수 없습니다."));
    }

    private void validateTeamLeader(Team team, Long userId) {
        if (!team.getLeader().getId().equals(userId)) {
            throw new ForbiddenException("팀장만 팀을 관리할 수 있습니다.");
        }
    }

    private List<TeamApplicationQuestionResponse> saveApplicationQuestions(
            Long teamId,
            List<CreateTeamQuestionRequest> questionRequests
    ) {
        if (questionRequests == null || questionRequests.isEmpty()) {
            return List.of();
        }

        List<TeamApplicationQuestion> questions = IntStream.range(0, questionRequests.size())
                .mapToObj(index -> {
                    CreateTeamQuestionRequest request = questionRequests.get(index);
                    return TeamApplicationQuestion.create(
                        teamId,
                        request.question(),
                        request.required(),
                        index + 1
                    );
                })
                .toList();

        return teamApplicationQuestionRepository.saveAll(questions)
                .stream()
                .map(TeamApplicationQuestionResponse::from)
                .toList();
    }

    private List<TeamRecruitmentResponse> saveRecruitments(
            Long teamId,
            List<CreateTeamRecruitmentRequest> recruitmentRequests
    ) {
        if (recruitmentRequests == null || recruitmentRequests.isEmpty()) {
            return List.of();
        }

        Set<String> requestedRoleCodes = recruitmentRequests.stream()
                .map(CreateTeamRecruitmentRequest::roleCode)
                .collect(Collectors.toSet());
        if (requestedRoleCodes.size() != recruitmentRequests.size()) {
            throw new IllegalArgumentException("같은 모집 분야를 중복 등록할 수 없습니다.");
        }

        Set<String> existingRoleCodes = profileRoleRepository.findAllByCodeIn(requestedRoleCodes)
                .stream()
                .map(ProfileRole::getCode)
                .collect(Collectors.toSet());
        if (!existingRoleCodes.equals(requestedRoleCodes)) {
            throw new IllegalArgumentException("존재하지 않는 모집 분야 코드가 포함되어 있습니다.");
        }

        List<TeamRecruitment> recruitments = recruitmentRequests.stream()
                .map(request -> TeamRecruitment.create(
                        teamId,
                        request.roleCode(),
                        request.requiredCount()
                ))
                .toList();

        return teamRecruitmentRepository.saveAll(recruitments)
                .stream()
                .map(TeamRecruitmentResponse::from)
                .toList();
    }

    private List<TeamApplicationAnswer> saveApplicationAnswers(
            Long applicationId,
            List<TeamApplicationQuestion> questions,
            List<TeamApplicationAnswerRequest> answerRequests
    ) {
        List<TeamApplicationAnswerRequest> normalizedAnswers =
                answerRequests == null ? List.of() : answerRequests;
        validateAnswers(questions, normalizedAnswers);

        Map<Long, TeamApplicationQuestion> questionById = questions.stream()
                .collect(Collectors.toMap(TeamApplicationQuestion::getId, Function.identity()));

        List<TeamApplicationAnswer> answers = normalizedAnswers.stream()
                .map(request -> TeamApplicationAnswer.create(
                        applicationId,
                        request.questionId(),
                        request.answer()
                ))
                .filter(answer -> questionById.containsKey(answer.getQuestionId()))
                .toList();

        return teamApplicationAnswerRepository.saveAll(answers);
    }

    private void validateAnswers(
            List<TeamApplicationQuestion> questions,
            List<TeamApplicationAnswerRequest> answers
    ) {
        Set<Long> questionIds = questions.stream()
                .map(TeamApplicationQuestion::getId)
                .collect(Collectors.toSet());

        Set<Long> answeredQuestionIds = new HashSet<>();
        for (TeamApplicationAnswerRequest answer : answers) {
            if (!questionIds.contains(answer.questionId())) {
                throw new IllegalArgumentException("지원서에 없는 질문에 대한 답변입니다.");
            }
            if (!answeredQuestionIds.add(answer.questionId())) {
                throw new IllegalArgumentException("같은 질문에 여러 번 답변할 수 없습니다.");
            }
        }

        boolean hasMissingRequiredAnswer = questions.stream()
                .filter(TeamApplicationQuestion::isRequired)
                .map(TeamApplicationQuestion::getId)
                .anyMatch(questionId -> !answeredQuestionIds.contains(questionId));

        if (hasMissingRequiredAnswer) {
            throw new IllegalArgumentException("필수 지원서 질문에 답변해야 합니다.");
        }
    }

    private List<TeamApplicationQuestion> findActiveQuestions(Long teamId) {
        return teamApplicationQuestionRepository.findAllByTeamIdAndStatusOrderByDisplayOrderAsc(
                teamId,
                TeamApplicationQuestion.Status.ACTIVE
        );
    }

    private List<TeamApplicationAnswerResponse> findAnswerResponses(TeamApplication application) {
        List<TeamApplicationQuestion> questions = findActiveQuestions(application.getTeamId());
        List<TeamApplicationAnswer> answers = teamApplicationAnswerRepository.findAllByApplicationId(application.getId());
        return toAnswerResponses(questions, answers);
    }

    private List<TeamApplicationAnswerResponse> toAnswerResponses(
            List<TeamApplicationQuestion> questions,
            List<TeamApplicationAnswer> answers
    ) {
        Map<Long, TeamApplicationQuestion> questionById = questions.stream()
                .collect(Collectors.toMap(TeamApplicationQuestion::getId, Function.identity()));

        return answers.stream()
                .filter(answer -> questionById.containsKey(answer.getQuestionId()))
                .map(answer -> TeamApplicationAnswerResponse.of(questionById.get(answer.getQuestionId()), answer))
                .sorted(Comparator.comparingInt(TeamApplicationAnswerResponse::displayOrder))
                .toList();
    }
}
