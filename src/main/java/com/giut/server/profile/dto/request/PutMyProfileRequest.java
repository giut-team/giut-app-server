package com.giut.server.profile.dto.request;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.giut.server.profile.entity.UserProfile;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

@Schema(description = "내 프로필 최초 등록 요청. 활동 이력은 전용 API로 등록합니다.")
// 제거한 활동 경험 태그·활동 이력을 보내는 예전 클라이언트 입력은 무시한다.
@JsonIgnoreProperties({"experienceTagIds", "activityHistories"})
public record PutMyProfileRequest(
        @Schema(description = "이름. 탭·개행과 앞뒤 공백을 제거한 뒤 제어 문자와 서식 문자를 검사합니다. 생략하거나 null이면 카카오·Apple 로그인 때 받은 이름을 그대로 씁니다.", example = "김민재", nullable = true, maxLength = 50)
        @Size(min = 1, max = 50, message = "이름은 탭·개행과 앞뒤 공백을 제거한 뒤 1자 이상 50자 이하여야 합니다.")
        @Pattern(regexp = "[^\\p{Cc}\\p{Cf}]*", message = "이름에는 제어 문자나 서식 문자를 넣을 수 없습니다.")
        String nickname,

        @Schema(description = "학과명. 한글 학과명 또는 Enum 코드 모두 입력할 수 있습니다.", example = "컴퓨터과학부")
        @NotNull(message = "학과는 필수입니다.")
        UserProfile.DepartmentType department,

        @Schema(description = "대표 역할 코드 목록. DEVELOPMENT, DESIGN, PLANNING, MARKETING 중 복수 선택할 수 있습니다.", example = "[\"DEVELOPMENT\", \"PLANNING\"]")
        @NotNull(message = "대표 역할은 1개 이상 선택해야 합니다.")
        @Size(min = 1, max = 4, message = "대표 역할은 1개 이상 4개 이하로 선택해야 합니다.")
        List<@NotBlank(message = "대표 역할 코드는 비어 있을 수 없습니다.") String> primaryRoles,

        @Schema(description = "세부 역할 목록. 대표 역할과 같은 분야의 역할만 선택할 수 있습니다.", example = "[\"BACKEND_DEVELOPER\", \"DATA_ANALYST\"]")
        @NotNull(message = "세부 역할은 1개 이상 선택해야 합니다.")
        @Size(min = 1, max = 3, message = "세부 역할은 1개 이상 3개 이하로 선택해야 합니다.")
        List<@NotBlank(message = "세부 역할 코드는 비어 있을 수 없습니다.") String> roles,

        @Schema(description = "현재 활동 상태", example = "LOOKING_FOR_TEAM", allowableValues = {"LOOKING_FOR_TEAM", "OPEN_TO_OFFERS", "RESTING"})
        @NotNull(message = "현재 활동 상태는 필수입니다.")
        UserProfile.ActivityStatus activityStatus,

        @Schema(description = "학년. 1~4는 해당 학년, 5는 5학년 이상, 6은 졸업입니다.", example = "3", minimum = "1", maximum = "6")
        @NotNull(message = "학년은 필수입니다.")
        @Min(value = 1, message = "학년은 1 이상이어야 합니다.")
        @Max(value = 6, message = "학년은 6 이하여야 합니다.")
        Short grade,

        @Schema(description = "프로필 이미지 URL. 업로드 API가 준 imageUrl만 넣을 수 있습니다.", example = "https://cdn.giut.com/profiles/7c9e6679-7425-40de-944b-e07fc1f90ae7.jpg", nullable = true)
        @Size(max = 2048, message = "프로필 이미지 URL은 2048자 이하여야 합니다.")
        String profileImageUrl,

        @Schema(description = "자기소개", example = "백엔드와 AI 프로젝트에 관심이 있습니다.", nullable = true)
        @Size(max = 200, message = "자기소개는 200자 이하여야 합니다.")
        String bio,

        @Schema(description = "기웃허브 공개 여부", example = "true")
        @NotNull(message = "프로필 공개 여부는 필수입니다.")
        Boolean searchable,

        @Schema(description = "기존 기술 스택 태그 ID 목록", example = "[1, 4]")
        @NotNull(message = "기술 스택 목록은 필수입니다. 선택하지 않았다면 빈 배열을 입력하세요.")
        @Size(max = 10, message = "기술 스택은 최대 10개까지 선택할 수 있습니다.")
        List<Long> skillTagIds,

        @Schema(description = "관심 분야 태그 ID 목록. 선택지는 공모전 카테고리와 같습니다.", example = "[21, 25]")
        @NotNull(message = "관심 분야 목록은 필수입니다. 선택하지 않았다면 빈 배열을 입력하세요.")
        @Size(max = UserProfile.MAX_INTERESTS, message = "관심 분야는 최대 {max}개까지 선택할 수 있습니다.")
        List<Long> interestTagIds
) {
    public PutMyProfileRequest {
        if (nickname != null) {
            // Bean Validation과 저장에 같은 값을 사용한다.
            nickname = stripNicknameWhitespace(nickname.replace("\t", "").replace("\r", "").replace("\n", ""));
        }
    }

    private static String stripNicknameWhitespace(String nickname) {
        int start = 0;
        int end = nickname.length();
        while (start < end && isNicknameWhitespace(nickname.charAt(start))) {
            start++;
        }
        while (start < end && isNicknameWhitespace(nickname.charAt(end - 1))) {
            end--;
        }
        return nickname.substring(start, end);
    }

    private static boolean isNicknameWhitespace(char character) {
        return Character.isWhitespace(character) || Character.isSpaceChar(character);
    }
}
