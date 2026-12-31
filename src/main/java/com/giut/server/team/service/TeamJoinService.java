package com.giut.server.team.service;

import com.giut.server.global.exception.ConflictException;
import com.giut.server.team.dto.response.ApproveTeamApplicationResponse;
import com.giut.server.team.dto.response.TeamInviteJoinResponse;
import jakarta.persistence.LockTimeoutException;
import jakarta.persistence.PessimisticLockException;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;

import java.util.function.Supplier;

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

    private <T> T retry(Supplier<T> operation) {
        // Each call goes through TeamService's transactional proxy and rolls back before retrying.
        for (int attempt = 1; ; attempt++) {
            try {
                return operation.get();
            } catch (PessimisticLockingFailureException | PessimisticLockException | LockTimeoutException exception) {
                if (attempt == 3) {
                    throw new ConflictException("팀 합류가 다른 요청과 겹쳤습니다. 잠시 후 다시 시도해 주세요.", exception);
                }
            }
        }
    }
}
