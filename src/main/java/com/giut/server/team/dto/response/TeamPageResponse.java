package com.giut.server.team.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

@Schema(description = "팀 목록 페이지")
public record TeamPageResponse(
        List<TeamSummaryResponse> teams,
        int page,
        int size,
        long totalElements,
        int totalPages,
        boolean hasNext
) {
}
