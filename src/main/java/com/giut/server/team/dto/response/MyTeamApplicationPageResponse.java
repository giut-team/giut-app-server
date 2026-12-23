package com.giut.server.team.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;

@Schema(description = "내 지원 또는 합류 제안 이력 페이지")
public record MyTeamApplicationPageResponse(
        List<TeamApplicationResponse> applications,
        boolean hasNext,
        Instant nextCursorAt,
        Long nextCursorId
) {
}
