package com.giut.server.team.service;

import com.giut.server.global.exception.ConflictException;
import com.giut.server.team.dto.response.ApproveTeamApplicationResponse;
import com.giut.server.team.dto.response.TeamDetailResponse;
import com.giut.server.team.dto.response.TeamInviteJoinResponse;
import jakarta.persistence.LockTimeoutException;
import jakarta.persistence.PessimisticLockException;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;

import java.util.function.Supplier;

/** 팀 행을 잠근 채 다른 회원 행도 잠그는 요청을, 교착이 나면 처음부터 다시 실행한다. */
@Service
@RequiredArgsConstructor
public class TeamJoinService {
    private final TeamService teamService;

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

    private <T> T retry(Supplier<T> operation) {
        // Each call goes through TeamService's transactional proxy and rolls back before retrying.
        for (int attempt = 1; ; attempt++) {
            try {
                return operation.get();
            } catch (PessimisticLockingFailureException | PessimisticLockException | LockTimeoutException exception) {
                if (attempt == 3) {
                    throw new ConflictException("다른 요청과 겹쳤습니다. 잠시 후 다시 시도해 주세요.", exception);
                }
            }
        }
    }
}
