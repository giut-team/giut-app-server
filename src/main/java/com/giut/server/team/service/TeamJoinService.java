package com.giut.server.team.service;

import com.giut.server.global.exception.ConflictException;
import com.giut.server.global.exception.ServiceUnavailableException;
import com.giut.server.profile.dto.request.CreateProfileReportRequest;
import com.giut.server.profile.dto.response.ProfileReportResponse;
import com.giut.server.profile.service.ProfileReportService;
import com.giut.server.team.dto.response.ApproveTeamApplicationResponse;
import com.giut.server.team.dto.response.TeamDetailResponse;
import com.giut.server.team.dto.response.TeamInviteJoinResponse;
import com.giut.server.user.dto.response.UserBlockResponse;
import com.giut.server.user.service.UserBlockService;
import jakarta.persistence.LockTimeoutException;
import jakarta.persistence.PessimisticLockException;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;

import java.util.function.Function;
import java.util.function.Supplier;

/** 팀 행을 잠근 채 다른 회원 행도 잠그는 요청을, 교착이 나면 처음부터 다시 실행한다. */
@Service
@RequiredArgsConstructor
public class TeamJoinService {
    private final TeamService teamService;
    private final UserBlockService userBlockService;
    private final ProfileReportService profileReportService;

    public UserBlockResponse block(Long currentUserId, Long targetUserId) {
        return retry(() -> userBlockService.block(currentUserId, targetUserId));
    }

    /** 앱이 409를 모두 "이미 신고한 프로필"로 안내하므로, 계속 겹쳐 접수하지 못하면 503으로 구분한다. */
    public ProfileReportResponse reportProfile(
            Long reporterId, Long targetUserId, CreateProfileReportRequest request) {
        return retry(() -> profileReportService.reportPublicProfile(reporterId, targetUserId, request),
                exception -> new ServiceUnavailableException("다른 요청과 겹쳐 신고하지 못했습니다. 잠시 후 다시 시도해 주세요."));
    }

    public ApproveTeamApplicationResponse approveApplication(
            Long leaderId, Long teamId, Long applicationId, String roleCode) {
        return retry(() -> teamService.approveApplication(leaderId, teamId, applicationId, roleCode));
    }

    public ApproveTeamApplicationResponse acceptInvitation(Long userId, Long teamId, Long invitationId) {
        return retry(() -> teamService.acceptInvitation(userId, teamId, invitationId));
    }

    public TeamInviteJoinResponse joinViaInviteLink(Long userId, Long teamId, String token) {
        return retry(() -> teamService.joinViaInviteLink(userId, teamId, token));
    }

    public TeamDetailResponse confirmParticipation(Long leaderId, Long teamId) {
        return retry(() -> teamService.confirmParticipation(leaderId, teamId));
    }

    public void deleteTeam(Long leaderId, Long teamId) {
        retry(() -> {
            teamService.deleteTeam(leaderId, teamId);
            return null;
        });
    }

    public void transferLeadership(Long leaderId, Long teamId, Long newLeaderId) {
        retry(() -> {
            teamService.transferLeadership(leaderId, teamId, newLeaderId);
            return null;
        });
    }

    private <T> T retry(Supplier<T> operation) {
        return retry(operation, exception ->
                new ConflictException("다른 요청과 겹쳤습니다. 잠시 후 다시 시도해 주세요.", exception));
    }

    private <T> T retry(Supplier<T> operation, Function<RuntimeException, RuntimeException> onExhausted) {
        // Each call goes through a transactional proxy and rolls back before retrying.
        for (int attempt = 1; ; attempt++) {
            try {
                return operation.get();
            } catch (PessimisticLockingFailureException | PessimisticLockException | LockTimeoutException exception) {
                if (attempt == 3) {
                    throw onExhausted.apply(exception);
                }
            }
        }
    }
}
