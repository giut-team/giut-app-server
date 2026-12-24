package com.giut.server.competition.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.giut.server.competition.entity.Competition;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.List;

public record AdminCompetitionResponse(
        Long id,
        String title,
        Competition.ActivityType activityType,
        String activityTypeName,
        Competition.Category category,
        String hostOrganization,
        String targetParticipants,
        String summary,
        String prizeInfo,
        Long totalPrizeAmount,
        Instant applicationStartAt,
        Instant applicationEndAt,
        Competition.PublicationStatus publicationStatus,
        Competition.VerificationStatus verificationStatus,
        Instant verifiedAt,
        CompetitionRegistrationSource registrationSource,
        @JsonInclude(JsonInclude.Include.NON_NULL) Long submittedByUserId,
        @JsonInclude(JsonInclude.Include.NON_NULL) String submissionSourceUrl,
        List<CompetitionUrlResponse> urls,
        Boolean isForEnrolledOnly,
        @Schema(description = "팀 참가 가능 여부. participationType이 TEAM 또는 BOTH면 true, 확인되지 않았으면 null입니다.", nullable = true)
        Boolean isTeam,
        @Schema(description = "참가 형태. 확인되지 않은 공모전은 null입니다.", example = "BOTH", nullable = true)
        Competition.ParticipationType participationType
) {

    public static AdminCompetitionResponse from(Competition competition, CompetitionRegistrationSource registrationSource,
                                                List<CompetitionUrlResponse> urls) {
        return new AdminCompetitionResponse(
                competition.getId(),
                competition.getTitle(),
                competition.getActivityType(),
                competition.getActivityType() == null ? null : competition.getActivityType().getDisplayName(),
                competition.getCategory(),
                competition.getHostOrganization(),
                competition.getTargetParticipants(),
                competition.getSummary(),
                competition.getPrizeInfo(),
                competition.getTotalPrizeAmount(),
                competition.getApplicationStartAt(),
                competition.getApplicationEndAt(),
                competition.getPublicationStatus(),
                competition.getVerificationStatus(),
                competition.getVerifiedAt(),
                competition.isMemberSubmission() ? CompetitionRegistrationSource.USER : registrationSource,
                competition.getSubmittedByUser() == null ? null : competition.getSubmittedByUser().getId(),
                competition.getSubmissionSourceUrl(),
                urls,
                competition.getIsForEnrolledOnly(),
                competition.getParticipationType() == null ? null : competition.getParticipationType().allowsTeam(),
                competition.getParticipationType()
        );
    }
}
