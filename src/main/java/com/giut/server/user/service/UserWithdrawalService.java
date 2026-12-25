package com.giut.server.user.service;

import com.giut.server.auth.repository.AppleRefreshTokenRepository;
import com.giut.server.global.exception.ConflictException;
import com.giut.server.global.exception.ForbiddenException;
import com.giut.server.profile.entity.UserProfile;
import com.giut.server.profile.repository.UserProfileRepository;
import com.giut.server.team.entity.Team;
import com.giut.server.team.repository.TeamRepository;
import com.giut.server.user.entity.User;
import com.giut.server.user.repository.UserPersonalDataRepository;
import com.giut.server.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class UserWithdrawalService {

    private final UserRepository userRepository;
    private final TeamRepository teamRepository;
    private final UserPersonalDataRepository personalDataRepository;
    private final UserProfileRepository userProfileRepository;
    private final AppleRefreshTokenRepository appleRefreshTokenRepository;

    @Transactional
    public void withdraw(Long userId) {
        // Team creation locks this same user before inserting a team.
        User user = userRepository.findByIdForUpdate(userId)
                .filter(found -> found.getStatus() == User.Status.ACTIVE)
                .orElseThrow(() -> new ForbiddenException("탈퇴할 수 없는 계정입니다."));
        if (user.getRole() == User.Role.ADMIN) {
            throw new ForbiddenException("관리자 계정은 회원 탈퇴 API를 사용할 수 없습니다.");
        }
        if (teamRepository.existsByLeader_IdAndStatusNot(userId, Team.Status.ARCHIVED)) {
            throw new ConflictException("팀장인 팀을 먼저 보관 처리한 후 탈퇴해 주세요.");
        }
        user.withdraw();
        erasePersonalData(user);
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
