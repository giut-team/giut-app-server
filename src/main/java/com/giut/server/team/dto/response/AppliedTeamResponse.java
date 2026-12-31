package com.giut.server.team.dto.response;

import com.giut.server.team.entity.Team;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

@Schema(description = "내 지원 내역에 표시할 팀 요약")
public record AppliedTeamResponse(
        String name,
        Team.Status status,
        long currentMemberCount,
        Short maxMemberCount,
        Long competitionId,
        String competitionTitle,
        @Schema(description = "공모전 접수 마감 시각. 마감일이 없으면 null입니다.", nullable = true)
        Instant competitionApplicationEndAt
) {
    public static AppliedTeamResponse of(Team team, long currentMemberCount) {
        return new AppliedTeamResponse(
                team.getName(), team.getStatus(), currentMemberCount, team.getMaxMemberCount(),
                team.getCompetition().getId(), team.getCompetition().getTitle(),
                team.getCompetition().getApplicationEndAt()
        );
    }
}
