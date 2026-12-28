package com.giut.server.profile.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

public record MyInterestsResponse(
        @Schema(description = "고를 수 있는 최대 개수. 바뀔 수 있으므로 앱에 고정하지 않고 이 값을 씁니다.", example = "3")
        int maxCount,

        @Schema(description = "내가 고른 관심 분야 태그 ID 목록. 고르지 않았거나 프로필이 없으면 빈 배열입니다.", example = "[120, 124]")
        List<Long> selectedTagIds,

        @Schema(description = "관심 분야 선택지. 공모전 카테고리와 같습니다.")
        List<ProfileTagSummaryResponse> options
) {
}
