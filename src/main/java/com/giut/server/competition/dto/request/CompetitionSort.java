package com.giut.server.competition.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.data.domain.Sort;

/**
 * 공개 공모전 목록 정렬(앱 정렬 시트: 마감 임박 순·최근 등록 순·조회수 순·스크랩 순).
 * 동률이면 최신 등록(ID 내림차순)을 앞에 둬 페이지 사이에 순서가 흔들리지 않게 한다.
 *
 * <p>네 정렬 모두 publication_status로 시작하는 인덱스 순서대로 읽어 매번 정렬(filesort)하지 않는다.
 * DEADLINE은 (deadline_sort_at, id DESC), 카테고리 필터가 있으면 (category, deadline_sort_at, id DESC),
 * LATEST는 id, VIEWS는 view_count, SCRAPS는 scrap_count 인덱스를 쓴다(Competition의 @Table 인덱스 참고).
 * deadline_sort_at은 마감일이 없으면 가장 늦은 시각이라 DEADLINE은 마감일 있음 → 상시 모집(9999-12-31) → 마감일 없음 순이다.
 * SCRAPS는 competitions.scrap_count(스크랩 추가·취소 트랜잭션에서 함께 갱신하는 비정규화 값)로 정렬한다.
 */
@Schema(description = "정렬 기준. DEADLINE: 마감 임박 순(마감 일시가 없는 공모전은 맨 뒤), LATEST: 최근 등록 순(기본), VIEWS: 조회수 순, SCRAPS: 스크랩 순")
public enum CompetitionSort {
    DEADLINE(Sort.by(Sort.Direction.ASC, "deadlineSortAt").and(Sort.by(Sort.Direction.DESC, "id"))),
    LATEST(Sort.by(Sort.Direction.DESC, "id")),
    VIEWS(Sort.by(Sort.Direction.DESC, "viewCount").and(Sort.by(Sort.Direction.DESC, "id"))),
    SCRAPS(Sort.by(Sort.Direction.DESC, "scrapCount").and(Sort.by(Sort.Direction.DESC, "id")));

    private final Sort sort;

    CompetitionSort(Sort sort) {
        this.sort = sort;
    }

    public Sort toSort() {
        return sort;
    }
}
