package com.giut.server.profile.dto.request;

import com.giut.server.profile.entity.UserProfile;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

@Schema(description = "내 관심 분야 저장 요청. 보낸 목록으로 전체를 바꿉니다.")
public record UpdateMyInterestsRequest(
        @Schema(description = "관심 분야 태그 ID 목록. 빈 배열을 보내면 모두 해제합니다.", example = "[120, 124]")
        @NotNull(message = "관심 분야 목록은 필수입니다. 선택하지 않았다면 빈 배열을 입력하세요.")
        @Size(max = UserProfile.MAX_INTERESTS, message = "관심 분야는 최대 {max}개까지 선택할 수 있습니다.")
        List<Long> interestTagIds
) {
}
