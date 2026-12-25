package com.giut.server.competition.dto.request;

import com.giut.server.competition.entity.Competition;
import com.giut.server.competition.dto.response.CompetitionRecruitmentStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDate;

public record CompetitionSearchRequest(
        @Schema(description = "0부터 시작하는 페이지 번호", example = "0", defaultValue = "0")
        @Min(value = 0, message = "page는 0 이상이어야 합니다.")
        Integer page,

        @Schema(description = "페이지 크기", example = "10", defaultValue = "10")
        @Min(value = 1, message = "size는 1 이상이어야 합니다.")
        @Max(value = 20, message = "size는 20 이하여야 합니다.")
        Integer size,

        @Schema(description = "제목 또는 주최 기관 검색어", example = "데이터")
        @Size(max = 100, message = "keyword는 100자 이하여야 합니다.")
        String keyword,

        @Schema(description = "공모전 카테고리", example = "WEB_MOBILE_IT")
        Competition.Category category,

        @Schema(description = "모집 상태", example = "OPEN")
        CompetitionRecruitmentStatus status,
        @Schema(description = "활동 유형. 분야 category와 독립적으로 적용합니다.", example = "HACKATHON")
        Competition.ActivityType activityType,

        @Schema(description = "정렬 기준. DEADLINE(마감 임박 순, 마감 일시가 없는 공모전은 맨 뒤), "
                + "LATEST(최근 등록 순, 기본), VIEWS(조회수 순), SCRAPS(스크랩 순). 동률이면 최근 등록 순입니다.", example = "DEADLINE", defaultValue = "LATEST")
        CompetitionSort sort,

        @Schema(description = "신청 기간 필터의 시작 날짜(한국 시간, 당일 포함). 이 날짜 이후에 하루라도 신청할 수 있는 공모전만 조회합니다. 마감일이 없는 공모전은 포함합니다.", example = "2026-12-22")
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
        LocalDate from,

        @Schema(description = "신청 기간 필터의 끝 날짜(한국 시간, 당일 포함). 이 날짜까지 신청을 시작하는 공모전만 조회합니다. 시작일이 없는 공모전은 포함합니다.", example = "2027-01-31")
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
        LocalDate to,

        @Schema(description = "참가 형태 필터. TEAM은 팀으로, INDIVIDUAL은 개인으로 참가할 수 있는 공모전만 조회합니다. 둘 다 가능한 공모전은 양쪽에 나오고, 참가 형태가 확인되지 않은 공모전은 제외합니다.", example = "TEAM")
        CompetitionParticipationFilter participation
) {

    public CompetitionSearchRequest(Integer page, Integer size, String keyword, Competition.Category category,
                                    CompetitionRecruitmentStatus status) {
        this(page, size, keyword, category, status, null, null, null, null, null);
    }

    public CompetitionSort sortOrDefault() {
        return sort == null ? CompetitionSort.LATEST : sort;
    }

    public int pageOrDefault() {
        return page == null ? 0 : page;
    }

    public int sizeOrDefault() {
        return size == null ? 10 : size;
    }

    @AssertTrue(message = "요청한 페이지가 너무 큽니다.")
    @Schema(hidden = true)
    public boolean isOffsetSupported() {
        return (long) pageOrDefault() * sizeOrDefault() <= Integer.MAX_VALUE;
    }

    public String normalizedKeyword() {
        return keyword == null || keyword.isBlank() ? null : keyword.trim();
    }
}
