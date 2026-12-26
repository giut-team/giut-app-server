package com.giut.server.profile.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

/** 공개 프로필 상세 화면에서 사용하는 응답이다. */
public record PublicProfileDetailResponse(
        String nickname,
        boolean universityVerified,
        @Schema(description = "현재 수락 또는 거절을 기다리는 팀 합류 제안 수", example = "2")
        long receivedProposalCount,
        @Schema(description = "현재 로그인 사용자가 이 프로필을 추천했는지 여부", example = "true")
        boolean recommended,
        @Schema(description = "이 사용자가 현재 받은 총 추천 수. 추천 취소 시 감소합니다.", example = "5")
        long recommendationCount,
        @Schema(description = "참여 기록이 있는 서로 다른 팀의 누적 개수. 팀장으로 생성한 팀과 탈퇴한 팀을 포함하며, 강퇴된 팀은 제외합니다.", example = "4")
        long collaborationCount,
        ProfileResponse profile
) {
}
