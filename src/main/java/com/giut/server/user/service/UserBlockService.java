package com.giut.server.user.service;

import com.giut.server.global.exception.ForbiddenException;
import com.giut.server.global.exception.ResourceNotFoundException;
import com.giut.server.team.entity.Team;
import com.giut.server.team.entity.TeamApplication;
import com.giut.server.team.repository.TeamApplicationRepository;
import com.giut.server.team.repository.TeamRepository;
import com.giut.server.user.dto.response.BlockedUserListResponse;
import com.giut.server.user.dto.response.UserBlockResponse;
import com.giut.server.user.entity.User;
import com.giut.server.user.entity.UserBlock;
import com.giut.server.user.repository.UserBlockRepository;
import com.giut.server.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class UserBlockService {
    private final UserBlockRepository blocks;
    private final UserRepository users;
    private final TeamRepository teams;
    private final TeamApplicationRepository teamApplications;

    // 기본 격리 수준에서는 조건에 맞지 않는 다른 팀의 지원 행까지 잠겨, 관계없는 팀의 요청과 교착될 수 있다.
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public UserBlockResponse block(Long currentUserId, Long targetUserId) {
        validateDistinct(currentUserId, targetUserId);
        Long firstId = Math.min(currentUserId, targetUserId);
        Long secondId = Math.max(currentUserId, targetUserId);
        // 팀 지원·초대·승인은 팀을 잠근 뒤 회원 행을 잠근다. 반대로 잠그면 교착되므로 차단도 팀부터 잠근다.
        lockTeamsLedBy(firstId);
        lockTeamsLedBy(secondId);
        // Match recommendation creation's ascending user-lock order to serialize concurrent writes.
        User first = lockUser(firstId);
        User second = lockUser(secondId);
        User actor = first.getId().equals(currentUserId) ? first : second;
        User target = first.getId().equals(targetUserId) ? first : second;
        requireActive(actor);
        requireActive(target);
        if (!blocks.existsByBlocker_IdAndBlockedUser_Id(currentUserId, targetUserId)) {
            blocks.saveAndFlush(UserBlock.create(actor, target));
        }
        // 회원 잠금을 기다리는 동안 새로 이끌게 된 팀도 포함하도록 팀을 다시 조회한다.
        cancelPendingTeamRequests(currentUserId, targetUserId);
        return new UserBlockResponse(targetUserId, true);
    }

    @Transactional
    public UserBlockResponse unblock(Long currentUserId, Long targetUserId) {
        validateDistinct(currentUserId, targetUserId);
        User first = lockUser(Math.min(currentUserId, targetUserId));
        User second = lockUser(Math.max(currentUserId, targetUserId));
        requireActive(first.getId().equals(currentUserId) ? first : second);
        // An inactive target can still be unblocked. Never remove the other user's block.
        blocks.deleteByBlocker_IdAndBlockedUser_Id(currentUserId, targetUserId);
        blocks.flush();
        return new UserBlockResponse(targetUserId, false);
    }

    @Transactional(readOnly = true)
    public UserBlockResponse getStatus(Long currentUserId, Long targetUserId) {
        requireActiveUser(currentUserId);
        return new UserBlockResponse(targetUserId,
                blocks.existsByBlocker_IdAndBlockedUser_Id(currentUserId, targetUserId));
    }

    @Transactional(readOnly = true)
    public BlockedUserListResponse getBlockedUsers(Long currentUserId, int page) {
        requireActiveUser(currentUserId);
        if (page < 0 || page > Integer.MAX_VALUE / 20) throw new IllegalArgumentException("page 범위가 올바르지 않습니다.");
        var result = blocks.findAllByBlocker_Id(currentUserId,
                PageRequest.of(page, 20, Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"))));
        var entries = result.getContent().stream().map(block -> new BlockedUserListResponse.BlockedUser(
                block.getBlockedUser().getId(), block.getBlockedUser().getNickname(), block.getCreatedAt())).toList();
        return new BlockedUserListResponse(entries, result.getNumber(), result.getSize(),
                result.getTotalElements(), result.getTotalPages(), result.hasNext());
    }

    @Transactional(readOnly = true)
    public void requireProfilesVisible(Long viewerId, Long targetUserId) {
        // Anonymous shared cards retain their existing limited token-only access policy.
        // 403이 아니라 404로 응답 — 서로 차단 관계라는 사실 자체를 상대가 알아채지 못하게 한다.
        if (viewerId != null && !viewerId.equals(targetUserId) && blocks.existsBetween(viewerId, targetUserId)) {
            throw new ResourceNotFoundException("공개 프로필을 찾을 수 없습니다.");
        }
    }

    /** 어느 쪽이 차단했든 같은 응답을 준다. */
    @Transactional(readOnly = true)
    public void requireCanInteract(Long firstUserId, Long secondUserId) {
        if (isBlockedBetween(firstUserId, secondUserId)) {
            throw new ForbiddenException("해당 사용자와 상호작용할 수 없습니다.");
        }
    }

    @Transactional(readOnly = true)
    public boolean isBlockedBetween(Long firstUserId, Long secondUserId) {
        return blocks.existsBetween(firstUserId, secondUserId);
    }

    @Transactional(readOnly = true)
    public Set<Long> findBlockedAmong(Long userId, Set<Long> otherIds) {
        return otherIds.isEmpty() ? Set.of() : blocks.findBlockedAmong(userId, otherIds);
    }

    /**
     * 둘 중 한 명이 팀장인 팀에서 서로에게 보낸 대기 중인 지원과 초대를 취소한다.
     * 지원·초대·수락도 팀 행을 먼저 잠그므로, 동시에 들어온 요청은 여기서 취소되거나 차단을 확인하고 거절된다.
     */
    private void cancelPendingTeamRequests(Long firstUserId, Long secondUserId) {
        // 요청을 잠근 채 다른 팀을 기다리면 그 팀에 지원하는 회원과 교착될 수 있어, 두 사람의 팀을 모두 먼저 잠근다.
        List<Long> firstTeamIds = lockTeamsLedBy(firstUserId);
        List<Long> secondTeamIds = lockTeamsLedBy(secondUserId);
        cancelPendingRequests(firstTeamIds, secondUserId);
        cancelPendingRequests(secondTeamIds, firstUserId);
    }

    private List<Long> lockTeamsLedBy(Long leaderUserId) {
        return teams.findAllByLeaderIdForUpdate(leaderUserId, Team.Status.ARCHIVED).stream()
                .map(Team::getId).toList();
    }

    private void cancelPendingRequests(List<Long> teamIds, Long userId) {
        if (teamIds.isEmpty()) {
            return;
        }
        teamApplications.findAllForUpdate(teamIds, userId, TeamApplication.Status.PENDING)
                .forEach(TeamApplication::cancel);
    }

    private void validateDistinct(Long first, Long second) {
        if (first.equals(second)) throw new IllegalArgumentException("자기 자신을 차단할 수 없습니다.");
    }

    private User lockUser(Long id) {
        return users.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("사용자를 찾을 수 없습니다."));
    }

    private void requireActiveUser(Long id) {
        requireActive(users.findById(id).orElseThrow(() -> new ResourceNotFoundException("사용자를 찾을 수 없습니다.")));
    }

    private void requireActive(User user) {
        if (user.getStatus() != User.Status.ACTIVE) throw new ResourceNotFoundException("사용자를 찾을 수 없습니다.");
    }
}
