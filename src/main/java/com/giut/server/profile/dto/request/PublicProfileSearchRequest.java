package com.giut.server.profile.dto.request;

import com.giut.server.profile.entity.ProfileRole;
import com.giut.server.profile.entity.UserProfile;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Objects;

public record PublicProfileSearchRequest(
        @Schema(description = "0부터 시작하는 페이지 번호", example = "0", defaultValue = "0")
        @Min(value = 0, message = "page는 0 이상이어야 합니다.")
        Integer page,

        @Schema(description = "페이지 크기", example = "10", defaultValue = "10")
        @Min(value = 1, message = "size는 1 이상이어야 합니다.")
        @Max(value = 20, message = "size는 20 이하여야 합니다.")
        Integer size,

        @Schema(description = "닉네임, 학과명, 소개, 기술 스택 이름 검색어", example = "React")
        @Size(max = 100, message = "keyword는 100자 이하여야 합니다.")
        String keyword,

        @Schema(description = "대표 역할 코드", example = "DEVELOPMENT")
        ProfileRole.PrimaryRole primaryRole,

        @Schema(description = "세부 역할 코드", example = "BACKEND_DEVELOPER")
        String role,

        @Schema(description = "현재 활동 상태", example = "LOOKING_FOR_TEAM")
        UserProfile.ActivityStatus activityStatus,

        @Schema(description = "학과 코드 또는 학과명. 여러 개를 보내면 그중 하나에 해당하는 프로필을 조회합니다.", example = "[\"COMPUTER_SCIENCE\", \"ARTIFICIAL_INTELLIGENCE\"]")
        List<String> department,

        @Schema(description = "학년. 1~4는 해당 학년, 5는 5학년 이상, 6은 졸업입니다. 여러 개를 보내면 그중 하나에 해당하는 프로필을 조회합니다.", example = "[3, 4]")
        List<@Min(value = 1, message = "grade는 1 이상이어야 합니다.")
             @Max(value = 6, message = "grade는 6 이하여야 합니다.") Short> grade,

        @Schema(description = "기술 스택 태그 ID", example = "1")
        @Positive(message = "skillTagId는 양수여야 합니다.")
        Long skillTagId
) {

    public int pageOrDefault() {
        return page == null ? 0 : page;
    }

    public int sizeOrDefault() {
        return size == null ? 10 : size;
    }

    public String normalizedKeyword() {
        return keyword == null || keyword.isBlank() ? null : keyword.trim();
    }

    public String normalizedRole() {
        return role == null || role.isBlank() ? null : role.trim();
    }

    public List<UserProfile.DepartmentType> departmentTypes() {
        return department == null ? List.of() : department.stream()
                .filter(StringUtils::hasText)
                .map(value -> UserProfile.DepartmentType.from(value.trim()))
                .distinct()
                .toList();
    }

    public List<Short> grades() {
        return grade == null ? List.of() : grade.stream().filter(Objects::nonNull).distinct().toList();
    }

    @AssertTrue(message = "요청한 페이지가 너무 큽니다.")
    @Schema(hidden = true)
    public boolean isOffsetSupported() {
        return (long) pageOrDefault() * sizeOrDefault() <= Integer.MAX_VALUE;
    }
}
