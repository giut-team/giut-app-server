package com.giut.server.team.service;

import com.giut.server.competition.entity.Competition;
import com.giut.server.team.dto.response.TeamScrapResponse;
import com.giut.server.team.entity.Team;
import com.giut.server.team.entity.TeamScrap;
import com.giut.server.user.entity.User;
import com.giut.server.global.exception.ResourceNotFoundException;
import com.giut.server.team.repository.TeamRepository;
import com.giut.server.team.repository.TeamScrapRepository;
import com.giut.server.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class TeamScrapService {

    private final TeamScrapRepository teamScrapRepository;
    private final TeamRepository teamRepository;
    private final UserRepository userRepository;

    @Transactional
    public TeamScrapResponse scrap(Long userId, Long teamId) {
        // Both add and remove serialize on the existing user row, even before a scrap exists.
        User user = userRepository.findByIdForUpdate(userId)
                .filter(found -> found.getStatus() == User.Status.ACTIVE)
                .orElseThrow(() -> new ResourceNotFoundException("사용자를 찾을 수 없습니다."));
        Team team = teamRepository.findWithCompetitionById(teamId)
                .filter(found -> found.getStatus() != Team.Status.ARCHIVED
                        && found.getCompetition().getPublicationStatus() != Competition.PublicationStatus.ARCHIVED)
                .orElseThrow(() -> new ResourceNotFoundException("팀을 찾을 수 없습니다."));
        if (!teamScrapRepository.existsByUser_IdAndTeam_Id(userId, teamId)) {
            teamScrapRepository.save(TeamScrap.create(user, team));
        }
        return new TeamScrapResponse(teamId, true);
    }

    @Transactional
    public TeamScrapResponse removeScrap(Long userId, Long teamId) {
        userRepository.findByIdForUpdate(userId);
        teamScrapRepository.deleteByUser_IdAndTeam_Id(userId, teamId);
        return new TeamScrapResponse(teamId, false);
    }
}
