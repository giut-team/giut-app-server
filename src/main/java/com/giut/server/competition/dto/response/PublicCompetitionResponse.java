package com.giut.server.competition.dto.response;

import com.giut.server.competition.entity.Competition;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

public record PublicCompetitionResponse(
        Long id,
        String title,
        Competition.ActivityType activityType,
        String activityTypeName,
        @Schema(description = "참가 형태. 확인되지 않은 공모전은 null입니다.", example = "BOTH", nullable = true)
        Competition.ParticipationType participationType,
        @Schema(description = "참가 형태 표시 이름. 참가 형태가 null이면 null입니다.", example = "팀 · 개인 모두", nullable = true)
        String participationTypeName,
        Competition.Category category,
        String categoryName,
        String hostOrganization,
        String summary,
        String prizeInfo,
        Long totalPrizeAmount,
        Instant applicationStartAt,
        Instant applicationEndAt,
        CompetitionRecruitmentStatus recruitmentStatus,
        String recruitmentStatusName,
        long viewCount,
        long scrapCount,
        @Schema(description = "요청한 사용자가 스크랩했는지 여부", example = "true")
        boolean scrapped,
        @Schema(description = "RECRUITING 상태의 팀 수. 공모전 마감일과 무관하게 팀 상태만 확인합니다.", example = "2")
        long teamCount,
        String primaryUrl,
        @Schema(description = "실제 검증 완료 여부. AUTO_VERIFIED 또는 MANUALLY_VERIFIED일 때만 true이며 게시·모집 상태와 무관합니다.", example = "true")
        boolean verified
) {

    public static PublicCompetitionResponse from(
            Competition competition,
            CompetitionRecruitmentStatus recruitmentStatus,
            String primaryUrl,
            long scrapCount,
            boolean scrapped,
            long teamCount
    ) {
        return new PublicCompetitionResponse(
                competition.getId(),
                competition.getTitle(),
                competition.getActivityType(),
                competition.getActivityType() == null ? null : competition.getActivityType().getDisplayName(),
                competition.getParticipationType(),
                competition.getParticipationType() == null ? null : competition.getParticipationType().getDisplayName(),
                competition.getCategory(),
                competition.getCategory().getDisplayName(),
                competition.getHostOrganization(),
                competition.getSummary(),
                competition.getPrizeInfo(),
                competition.getTotalPrizeAmount(),
                competition.getApplicationStartAt(),
                competition.getApplicationEndAt(),
                recruitmentStatus,
                recruitmentStatus.getDisplayName(),
                competition.getViewCount(),
                scrapCount,
                scrapped,
                teamCount,
                primaryUrl,
                competition.isVerified()
        );
    }

    public PublicCompetitionResponse withScrapSummary(long scrapCount, boolean scrapped) {
        return new PublicCompetitionResponse(
                id, title, activityType, activityTypeName, participationType, participationTypeName,
                category, categoryName, hostOrganization, summary,
                prizeInfo, totalPrizeAmount, applicationStartAt, applicationEndAt, recruitmentStatus,
                recruitmentStatusName, viewCount, scrapCount, scrapped, teamCount, primaryUrl, verified);
    }
}
