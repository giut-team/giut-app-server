package com.giut.server.user.service;

import com.giut.server.auth.repository.AppleRefreshTokenRepository;
import com.giut.server.global.exception.ConflictException;
import com.giut.server.global.exception.ForbiddenException;
import com.giut.server.profile.entity.UserProfile;
import com.giut.server.profile.repository.UserProfileRepository;
import com.giut.server.team.entity.Team;
import com.giut.server.team.entity.TeamMember;
import com.giut.server.team.entity.TeamApplication;
import com.giut.server.team.repository.TeamMemberRepository;
import com.giut.server.team.repository.TeamApplicationRepository;
import com.giut.server.team.repository.TeamRepository;
import com.giut.server.team.service.TeamNotifier;
import com.giut.server.user.entity.User;
import com.giut.server.user.repository.UserPersonalDataRepository;
import com.giut.server.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

@Service
@RequiredArgsConstructor
public class UserWithdrawalService {

    private final UserRepository userRepository;
    private final TeamRepository teamRepository;
    private final TeamMemberRepository teamMemberRepository;
    private final TeamApplicationRepository teamApplicationRepository;
    private final TeamNotifier teamNotifier;
    private final UserPersonalDataRepository personalDataRepository;
    private final UserProfileRepository userProfileRepository;
    private final AppleRefreshTokenRepository appleRefreshTokenRepository;
    private final PlatformTransactionManager transactionManager;
    private final Clock clock;

    public void withdraw(Long userId) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            withdrawInTransaction(userId);
            return;
        }
        TransactionTemplate transactionTemplate = new TransactionTemplate(transactionManager);
        for (int attempt = 1; attempt <= 3; attempt++) {
            try {
                transactionTemplate.executeWithoutResult(status -> withdrawInTransaction(userId));
                return;
            } catch (PessimisticLockingFailureException | jakarta.persistence.PessimisticLockException
                     | jakarta.persistence.LockTimeoutException exception) {
                if (attempt == 3) {
                    throw new ConflictException("회원 탈퇴가 다른 요청과 겹쳤습니다. 잠시 후 다시 시도해 주세요.");
                }
            }
        }
    }

    private void withdrawInTransaction(Long userId) {
        // Team creation locks this same user before inserting a team.
        User user = userRepository.findByIdForUpdate(userId)
                .filter(found -> found.getStatus() == User.Status.ACTIVE)
                .orElseThrow(() -> new ForbiddenException("탈퇴할 수 없는 계정입니다."));
        if (user.getRole() == User.Role.ADMIN) {
            throw new ForbiddenException("관리자 계정은 회원 탈퇴 API를 사용할 수 없습니다.");
        }
        var ledTeamIds = teamRepository.findAllByLeader_Id(userId).stream()
                .map(Team::getId).sorted().toList();
        for (Long teamId : ledTeamIds) {
            Team team = teamRepository.findByIdForUpdate(teamId).orElseThrow();
            if (team.getStatus() == Team.Status.ARCHIVED || !team.getLeader().getId().equals(userId)) {
                continue;
            }
            Instant applicationEndAt = team.getCompetition().getApplicationEndAt();
            if (team.getStatus() == Team.Status.RECRUITING
                    && applicationEndAt != null && !applicationEndAt.isAfter(clock.instant())) {
                team.closeRecruitment();
            }
            var candidates = teamMemberRepository.findAllByTeamIdAndStatus(teamId, TeamMember.Status.ACTIVE).stream()
                    .filter(member -> !member.getUserId().equals(userId))
                    .sorted(java.util.Comparator.comparing(TeamMember::getJoinedAt).thenComparing(TeamMember::getId))
                    .toList();
            boolean transferred = false;
            boolean hasActiveCandidate = false;
            for (TeamMember candidate : candidates) {
                User successor = userRepository.findByIdForUpdate(candidate.getUserId()).orElse(null);
                if (successor == null || successor.getStatus() != User.Status.ACTIVE) {
                    continue;
                }
                hasActiveCandidate = true;
                if (team.getStatus() == Team.Status.RECRUITING
                        && teamRepository.existsByCompetition_IdAndLeader_IdAndStatus(
                                team.getCompetition().getId(), successor.getId(), Team.Status.RECRUITING)) {
                    continue;
                }
                candidate.transferRole(TeamMember.Role.LEADER);
                team.transferLeadership(successor);
                teamNotifier.notifyNewLeader(team);
                transferred = true;
                break;
            }
            if (!transferred) {
                if (hasActiveCandidate) {
                    throw new ConflictException("팀장을 위임할 수 있는 활성 팀원이 없습니다.");
                }
                team.archive();
                var pending = teamApplicationRepository.findAllByTeamIdAndStatus(
                        teamId, TeamApplication.Status.PENDING);
                teamNotifier.notifyDeleted(team, List.of(), pending);
                pending.forEach(TeamApplication::cancel);
            }
        }
        teamMemberRepository.findAllByUserIdAndStatus(userId, TeamMember.Status.ACTIVE)
                .forEach(TeamMember::leave);
        teamApplicationRepository.findAllByUserIdAndStatus(userId, TeamApplication.Status.PENDING)
                .forEach(TeamApplication::cancel);
        user.withdraw();
        erasePersonalData(user);
    }

    /**
     * 탈퇴한 회원이 연결을 끊기 전에 같은 소셜 계정으로 다시 가입할 때, 예전 회원에게서 소셜 회원 ID를 뗀다.
     * 예전 방식으로 탈퇴해 개인정보가 남아 있는 회원도 이때 지운다. 새 회원을 저장하기 전에 로그인 트랜잭션 안에서 부른다.
     */
    @Transactional
    public void releaseSocialId(User withdrawn, User.OAuthProvider provider) {
        // 같은 회원의 로그인이 동시에 오면 아래 삭제끼리 교착이 나므로 회원 행부터 잠가 차례로 처리한다.
        userRepository.findByIdForUpdate(withdrawn.getId());
        erasePersonalData(withdrawn);
        withdrawn.releaseSocialId(provider);
        // 같은 소셜 회원 ID가 두 행에 있으면 UNIQUE에 걸리므로 먼저 반영한다.
        userRepository.flush();
    }

    /** 팀·채팅·지원 기록과 추천·스크랩은 남긴다. 다른 회원에게는 "탈퇴한 회원"으로 보인다. */
    private void erasePersonalData(User user) {
        user.erasePersonalInfo();
        personalDataRepository.deleteAllByUserId(user.getId());
        // 신고 기록이 프로필 행을 참조하므로 행은 두고 내용만 비운다.
        userProfileRepository.findById(user.getId()).ifPresent(profile ->
                profile.update(UserProfile.ActivityStatus.RESTING, null, null, null, null, false, "[]"));
        // 예약 작업은 끊을 연결이 남은 회원만 처리하므로, 더 끊을 것이 없는 소셜 회원 ID는 여기서 지운다.
        if (user.getKakaoUnlinkedAt() != null) {
            user.releaseSocialId(User.OAuthProvider.KAKAO);
        }
        if (!appleRefreshTokenRepository.existsByUser_Id(user.getId())) {
            user.releaseSocialId(User.OAuthProvider.APPLE);
        }
    }
}
